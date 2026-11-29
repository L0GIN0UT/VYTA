package app.vyta.shared.account

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.AuthFixture
import app.vyta.shared.auth.AuthJson
import app.vyta.shared.auth.InMemoryTokenStore
import app.vyta.shared.auth.SessionDto
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.json
import app.vyta.shared.auth.problem
import app.vyta.shared.auth.sessionJson
import app.vyta.shared.auth.storedSession
import app.vyta.shared.auth.testUser
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountPasswordRepositoryTest {
    private val goodPassword = "Kestrel-2027-lake"

    private fun HttpRequestData.bodyText(): String = (body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    private suspend fun signedIn(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Pair<AuthFixture, AccountPasswordRepository> {
        val fixture = AuthFixture(InMemoryTokenStore(storedSession()), handler = handler)
        fixture.sessions.restore()
        val api = KtorAccountPasswordApi(fixture.client, ApiConfig("https://api.test"))
        return fixture to
            DefaultAccountPasswordRepository(api, fixture.sessions, fixture.api, fixture.lock, fixture.scheduler)
    }

    @Test
    fun startingAChangeSendsTheCurrentPasswordWithTheBearerToken() =
        runTest {
            val (fixture, repo) =
                signedIn { request ->
                    assertEquals("/v1/me/password/start", request.url.encodedPath)
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("Bearer old", request.headers[HttpHeaders.Authorization])
                    assertEquals("""{"current_password":"pw-now"}""", request.bodyText())
                    json("{}", HttpStatusCode.Accepted)
                }

            val result = repo.startChange("pw-now")

            assertEquals(PasswordResult.Success(Unit), result)
            assertEquals(1, fixture.count("/v1/me/password/start"))
        }

    @Test
    fun aWrongCurrentPasswordIsReportedAsSuch() =
        runTest {
            val (_, repo) = signedIn { problem(HttpStatusCode.Forbidden, "invalid_password") }

            assertEquals(PasswordResult.Failure(PasswordError.WrongCurrentPassword), repo.startChange("nope"))
        }

    @Test
    fun rateLimitCarriesTheRetryAfterSeconds() =
        runTest {
            val (_, repo) = signedIn { problem(HttpStatusCode.TooManyRequests, "rate_limited", "90") }

            assertEquals(PasswordResult.Failure(PasswordError.RateLimited(90)), repo.startChange("pw"))
        }

    @Test
    fun completingTheChangeInstallsTheFreshSessionOfThisDevice() =
        runTest {
            val (fixture, repo) =
                signedIn { request ->
                    assertEquals("/v1/me/password/complete", request.url.encodedPath)
                    assertEquals("""{"code":"482915","new_password":"$goodPassword"}""", request.bodyText())
                    json(sessionJson("new-access", "new-refresh"))
                }

            val result = repo.completeChange("482915", goodPassword)

            assertEquals(PasswordResult.Success(Unit), result)
            assertEquals("new-access", fixture.store.session?.accessToken)
            assertEquals("new-refresh", fixture.store.session?.refreshToken)
            assertEquals(SessionState.SignedIn(testUser), fixture.sessions.state.value)
        }

    @Test
    fun aWrongCodeLeavesTheCurrentSessionUntouched() =
        runTest {
            val (fixture, repo) = signedIn { problem(HttpStatusCode.BadRequest, "code_invalid") }

            assertEquals(PasswordResult.Failure(PasswordError.CodeInvalid), repo.completeChange("000000", goodPassword))
            assertEquals("old", fixture.store.session?.accessToken)
        }

    @Test
    fun aWeakPasswordFromTheServerIsReported() =
        runTest {
            val (_, repo) = signedIn { problem(HttpStatusCode.UnprocessableEntity, "weak_password") }

            assertEquals(
                PasswordResult.Failure(PasswordError.WeakPassword),
                repo.completeChange("482915", goodPassword),
            )
        }

    @Test
    fun theForgotFlowUsesItsOwnEndpointsAndInstallsTheSessionToo() =
        runTest {
            val (fixture, repo) =
                signedIn { request ->
                    when (request.url.encodedPath) {
                        "/v1/me/password/forgot-start" -> {
                            assertEquals("{}", request.bodyText())
                            json("{}", HttpStatusCode.Accepted)
                        }

                        "/v1/me/password/complete-forgot" -> {
                            assertEquals("""{"code":"482915","new_password":"$goodPassword"}""", request.bodyText())
                            json(sessionJson("forgot-access", "forgot-refresh"))
                        }

                        else -> {
                            error("unexpected ${request.url}")
                        }
                    }
                }

            assertEquals(PasswordResult.Success(Unit), repo.startForgot())
            assertEquals(PasswordResult.Success(Unit), repo.completeForgot("482915", goodPassword))
            assertEquals("forgot-access", fixture.store.session?.accessToken)
        }

    @Test
    fun invalidInputNeverReachesTheNetwork() =
        runTest {
            val (fixture, repo) = signedIn { error("the network must not be used") }

            assertEquals(PasswordResult.Failure(PasswordError.WeakPassword), repo.completeChange("482915", "short"))
            assertEquals(
                PasswordResult.Failure(PasswordError.WeakPassword),
                repo.completeForgot("482915", "x".repeat(129)),
            )
            assertEquals(PasswordResult.Failure(PasswordError.CodeInvalid), repo.completeChange("12345", goodPassword))
            assertEquals(PasswordResult.Failure(PasswordError.CodeInvalid), repo.completeForgot("12a456", goodPassword))
            assertEquals(PasswordResult.Failure(PasswordError.WrongCurrentPassword), repo.startChange(""))
            assertEquals(0, fixture.requests.size)
        }

    @Test
    fun aSessionOfAnotherUserIsNeverInstalled() =
        runTest {
            val other = sessionJson("x", "y").replace("\"u-1\"", "\"u-2\"")
            val (fixture, repo) = signedIn { json(other) }

            val result = repo.completeChange("482915", goodPassword)

            assertIs<PasswordResult.Failure>(result)
            assertEquals("old", fixture.store.session?.accessToken)
        }

    @Test
    fun aSignOutDuringTheCallIsNeverUndoneAndTheNewTokenIsRevoked() =
        runTest {
            val (fixture, _) = signedIn { request -> json("{}", HttpStatusCode.OK) }
            val racing =
                object : AccountPasswordApi {
                    override suspend fun start(currentPassword: String) = PasswordResult.Success(Unit)

                    override suspend fun forgotStart() = PasswordResult.Success(Unit)

                    override suspend fun complete(code: String, newPassword: String): PasswordResult<SessionDto> {
                        // The user signs out while the answer is on its way.
                        fixture.sessions.clear()
                        return PasswordResult.Success(
                            AuthJson.decodeFromString(SessionDto.serializer(), sessionJson("late", "late-refresh")),
                        )
                    }

                    override suspend fun completeForgot(code: String, newPassword: String) = complete(code, newPassword)
                }
            val repo =
                DefaultAccountPasswordRepository(racing, fixture.sessions, fixture.api, fixture.lock, fixture.scheduler)

            val result = repo.completeChange("482915", goodPassword)

            assertIs<PasswordResult.Failure>(result)
            assertNull(fixture.store.session, "the signed-out session must stay gone")
            assertEquals(SessionState.SignedOut, fixture.sessions.state.value)
            assertEquals(1, fixture.count("/v1/auth/logout"), "the unused refresh token is revoked")
            assertTrue(
                fixture.requests
                    .single { it.url.encodedPath == "/v1/auth/logout" }
                    .bodyText()
                    .contains("late-refresh"),
            )
        }

    @Test
    fun anOfflineDeviceGetsANetworkError() =
        runTest {
            val (_, repo) = signedIn { error("offline") }

            assertEquals(PasswordResult.Failure(PasswordError.Network), repo.startForgot())
        }

    @Test
    fun anExpiredSessionIsReportedSoTheUiCanLeave() =
        runTest {
            val (fixture, repo) = signedIn { problem(HttpStatusCode.Unauthorized, "token_invalid") }

            val result = repo.startChange("pw")

            assertEquals(PasswordResult.Failure(PasswordError.SessionExpired), result)
            // The failed refresh ended the session; the app routes to sign-in by itself.
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.sessions.state.value)
        }

    @Test
    fun anUnknownProblemKeepsStatusAndCodeButNeverTheBody() =
        runTest {
            val (_, repo) = signedIn { problem(HttpStatusCode.InternalServerError, "boom") }

            val result = repo.startForgot()

            assertEquals(PasswordResult.Failure(PasswordError.Unknown(500, "boom")), result)
        }
}

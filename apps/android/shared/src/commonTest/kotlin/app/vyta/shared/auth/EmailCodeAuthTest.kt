package app.vyta.shared.auth

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Client side of the e-mail-code auth contract (v1): registration and password recovery. */
class EmailCodeAuthTest {
    private val goodInvite = "ABCD-EFGH-JKMN"
    private val goodPassword = "correct horse"

    private fun bodyOf(fixture: AuthFixture, index: Int = 0): String =
        (fixture.requests[index].body as TextContent).text

    private fun fixture(
        handler:
            suspend io.ktor.client.engine.mock.MockRequestHandleScope.(
                io.ktor.client.request.HttpRequestData,
            ) -> io.ktor.client.request.HttpResponseData,
    ) = AuthFixture(InMemoryTokenStore(), handler = handler)

    @Test
    fun registerStartSendsNormalizedInviteAndEmail() =
        runTest {
            val fixture = fixture { json("{}", HttpStatusCode.Accepted) }
            val result = fixture.repository.registerStart(" abcd-efgh-jkmn ", " A@B.ru ")
            assertEquals(AuthResult.Success(Unit), result)
            assertEquals(
                "/v1/auth/register/start",
                fixture.requests
                    .single()
                    .url.encodedPath,
            )
            assertEquals(HttpMethod.Post, fixture.requests.single().method)
            assertEquals("""{"invite_code":"ABCDEFGHJKMN","email":"a@b.ru"}""", bodyOf(fixture))
        }

    @Test
    fun registerStartRejectsBadInputWithoutNetwork() =
        runTest {
            val fixture = fixture { error("network must not be used") }
            val repo = fixture.repository
            assertEquals(AuthResult.Failure(AuthError.InviteInvalid), repo.registerStart("short", "a@b.ru"))
            assertEquals(AuthResult.Failure(AuthError.InvalidEmail), repo.registerStart(goodInvite, "nope"))
            assertEquals(0, fixture.requests.size)
        }

    @Test
    fun registerStartMapsServerProblems() =
        runTest {
            val invalid = fixture { problem(HttpStatusCode.BadRequest, "invite_invalid") }
            assertEquals(
                AuthResult.Failure(AuthError.InviteInvalid),
                invalid.repository.registerStart(goodInvite, "a@b.ru"),
            )
            val cooldown = fixture { problem(HttpStatusCode.TooManyRequests, "code_cooldown", "30") }
            assertEquals(
                AuthResult.Failure(AuthError.CodeCooldown(30)),
                cooldown.repository.registerStart(goodInvite, "a@b.ru"),
            )
            val offline = fixture { error("offline") }
            assertEquals(AuthResult.Failure(AuthError.Network), offline.repository.registerStart(goodInvite, "a@b.ru"))
        }

    @Test
    fun registerVerifyReturnsTheToken() =
        runTest {
            val fixture = fixture { json("""{"registration_token":"reg-1","expires_in_s":600}""") }
            val result = fixture.repository.registerVerify(" A@B.ru ", "123456")
            assertEquals(AuthResult.Success(VerifiedToken("reg-1", 600)), result)
            assertEquals(
                "/v1/auth/register/verify",
                fixture.requests
                    .single()
                    .url.encodedPath,
            )
            assertEquals("""{"email":"a@b.ru","code":"123456"}""", bodyOf(fixture))
        }

    @Test
    fun verifyRejectsAMalformedCodeWithoutNetwork() =
        runTest {
            val fixture = fixture { error("network must not be used") }
            val repo = fixture.repository
            assertEquals(AuthResult.Failure(AuthError.CodeInvalid), repo.registerVerify("a@b.ru", "12345"))
            assertEquals(AuthResult.Failure(AuthError.CodeInvalid), repo.passwordVerify("a@b.ru", "12a456"))
            assertEquals(0, fixture.requests.size)
        }

    @Test
    fun verifyMapsWrongCodeAndRateLimit() =
        runTest {
            val wrong = fixture { problem(HttpStatusCode.BadRequest, "code_invalid") }
            assertEquals(AuthResult.Failure(AuthError.CodeInvalid), wrong.repository.registerVerify("a@b.ru", "123456"))
            val locked = fixture { problem(HttpStatusCode.TooManyRequests, "rate_limited", "3600") }
            assertEquals(
                AuthResult.Failure(AuthError.RateLimited(3600)),
                locked.repository.passwordVerify("a@b.ru", "123456"),
            )
        }

    @Test
    fun registerCompleteStartsTheSessionLikeLogin() =
        runTest {
            val fixture =
                fixture { request ->
                    assertEquals("/v1/auth/register/complete", request.url.encodedPath)
                    json(sessionJson("acc", "ref"), HttpStatusCode.Created)
                }
            val result = fixture.repository.registerComplete(VerifiedToken("reg-1", 600), goodPassword)
            assertEquals(AuthResult.Success(testUser), result)
            assertEquals("""{"registration_token":"reg-1","password":"$goodPassword"}""", bodyOf(fixture))
            assertEquals("acc", fixture.store.session?.accessToken)
            assertEquals(SessionState.SignedIn(testUser), fixture.repository.currentUser.value)
            assertEquals(listOf("onLogin(u-1)", "requestSync"), fixture.journal)
        }

    @Test
    fun registerCompleteChecksThePasswordLocallyAndMapsServerProblems() =
        runTest {
            val token = VerifiedToken("t", 600)
            val local = fixture { error("network must not be used") }
            assertEquals(AuthResult.Failure(AuthError.WeakPassword), local.repository.registerComplete(token, "short"))
            val expired = fixture { problem(HttpStatusCode.BadRequest, "registration_token_invalid") }
            assertEquals(
                AuthResult.Failure(AuthError.FlowTokenInvalid),
                expired.repository.registerComplete(token, goodPassword),
            )
            assertNull(expired.store.session)
            val weak = fixture { problem(HttpStatusCode.UnprocessableEntity, "weak_password") }
            assertEquals(
                AuthResult.Failure(AuthError.WeakPassword),
                weak.repository.registerComplete(token, goodPassword),
            )
        }

    @Test
    fun passwordForgotAlwaysLooksTheSame() =
        runTest {
            val fixture = fixture { json("{}", HttpStatusCode.Accepted) }
            assertEquals(AuthResult.Success(Unit), fixture.repository.passwordForgot(" A@B.ru "))
            assertEquals(
                "/v1/auth/password/forgot",
                fixture.requests
                    .single()
                    .url.encodedPath,
            )
            assertEquals("""{"email":"a@b.ru"}""", bodyOf(fixture))
            assertEquals(AuthResult.Failure(AuthError.InvalidEmail), fixture.repository.passwordForgot("nope"))
        }

    @Test
    fun passwordVerifyAndResetFollowTheContractAndKeepTheUserSignedOut() =
        runTest {
            val fixture =
                fixture { request ->
                    when (request.url.encodedPath) {
                        "/v1/auth/password/verify" -> json("""{"reset_token":"rst-1","expires_in_s":600}""")
                        else -> respond("", HttpStatusCode.NoContent)
                    }
                }
            val token = (fixture.repository.passwordVerify("a@b.ru", "123456") as AuthResult.Success).value
            assertEquals(VerifiedToken("rst-1", 600), token)
            assertEquals(AuthResult.Success(Unit), fixture.repository.passwordReset(token, goodPassword))
            assertEquals(
                "/v1/auth/password/reset",
                fixture.requests
                    .last()
                    .url.encodedPath,
            )
            assertEquals("""{"reset_token":"rst-1","new_password":"$goodPassword"}""", bodyOf(fixture, 1))
            // 204: every session was revoked server-side; the user signs in again, nothing is persisted here.
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
        }

    @Test
    fun passwordResetMapsProblems() =
        runTest {
            val token = VerifiedToken("t", 600)
            val local = fixture { error("network must not be used") }
            assertEquals(AuthResult.Failure(AuthError.WeakPassword), local.repository.passwordReset(token, "short"))
            val expired = fixture { problem(HttpStatusCode.BadRequest, "reset_token_invalid") }
            assertEquals(
                AuthResult.Failure(AuthError.FlowTokenInvalid),
                expired.repository.passwordReset(token, goodPassword),
            )
            val offline = fixture { error("offline") }
            assertIs<AuthResult.Failure>(offline.repository.passwordReset(token, goodPassword))
        }

    @Test
    fun aRateLimitOnRegisterStartAndForgotIsATypedFailureWithRetryAfter() =
        runTest {
            val limited = fixture { problem(HttpStatusCode.TooManyRequests, "rate_limited", "120") }
            assertEquals(
                AuthResult.Failure(AuthError.RateLimited(120)),
                limited.repository.registerStart(goodInvite, "a@b.ru"),
            )
            assertEquals(AuthResult.Failure(AuthError.RateLimited(120)), limited.repository.passwordForgot("a@b.ru"))
        }

    @Test
    fun everyCodeOfTheContractMapsToItsTypedError() {
        assertEquals(AuthError.CodeInvalid, mapProblem(400, "code_invalid"))
        assertEquals(AuthError.FlowTokenInvalid, mapProblem(400, "registration_token_invalid"))
        assertEquals(AuthError.FlowTokenInvalid, mapProblem(400, "reset_token_invalid"))
        assertEquals(AuthError.RateLimited(30), mapProblem(429, "rate_limited", 30))
        assertEquals(AuthError.CodeCooldown(30), mapProblem(429, "code_cooldown", 30))
        assertEquals(AuthError.WeakPassword, mapProblem(422, "weak_password"))
        assertEquals(AuthError.InviteInvalid, mapProblem(400, "invite_invalid"))
    }
}

package app.vyta.shared.auth

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthRepositoryTest {
    private val goodCode = "ABCD-EFGH-JKMN"
    private val goodPassword = "correct horse"

    @Test
    fun registerPersistsSessionAndSendsNormalizedBody() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore()) { request ->
                    assertEquals("/v1/auth/register", request.url.encodedPath)
                    json(sessionJson("acc", "ref"), HttpStatusCode.Created)
                }
            val result = fixture.repository.register(" abcd-efgh-jkmn ", " A@B.ru ", goodPassword)
            assertEquals(AuthResult.Success(testUser), result)
            assertEquals("acc", fixture.store.session?.accessToken)
            assertEquals("ref", fixture.store.session?.refreshToken)
            assertEquals(SessionState.SignedIn(testUser), fixture.repository.currentUser.value)
        }

    @Test
    fun loginPersistsSession() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore()) { json(sessionJson("acc", "ref")) }
            assertIs<AuthResult.Success<User>>(fixture.repository.login("a@b.ru", "x"))
            assertEquals("acc", fixture.store.session?.accessToken)
            assertEquals(SessionState.SignedIn(testUser), fixture.repository.currentUser.value)
        }

    @Test
    fun serverErrorsAreMappedAndNothingIsPersisted() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore()) { problem(HttpStatusCode.TooManyRequests, "rate_limited", "42") }
            val result = fixture.repository.login("a@b.ru", "pw")
            assertEquals(AuthResult.Failure(AuthError.RateLimited(42)), result)
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
        }

    @Test
    fun invalidInputNeverHitsNetwork() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore()) { error("network must not be used") }
            val repo = fixture.repository
            assertEquals(AuthResult.Failure(AuthError.InviteInvalid), repo.register("short", "a@b.ru", goodPassword))
            assertEquals(AuthResult.Failure(AuthError.InvalidEmail), repo.register(goodCode, "nope", goodPassword))
            assertEquals(AuthResult.Failure(AuthError.WeakPassword), repo.register(goodCode, "a@b.ru", "short"))
            assertEquals(AuthResult.Failure(AuthError.InvalidEmail), repo.login("nope", "pw"))
            assertEquals(0, fixture.requests.size)
        }

    @Test
    fun networkFailureIsMapped() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore()) { error("offline") }
            assertEquals(AuthResult.Failure(AuthError.Network), fixture.repository.login("a@b.ru", "pw"))
        }

    @Test
    fun logoutClearsEvenWhenNetworkFails() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore(storedSession())) { error("offline") }
            fixture.repository.restore()
            assertEquals(SessionState.SignedIn(testUser), fixture.repository.currentUser.value)
            fixture.repository.logout()
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
            assertEquals(1, fixture.count("/v1/auth/logout"))
        }

    @Test
    fun logoutSendsRefreshTokenWithoutBearer() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore(storedSession())) { respond204() }
            fixture.repository.logout()
            val request = fixture.requests.single()
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(HttpMethod.Post, request.method)
        }

    @Test
    fun concurrent401sTriggerExactlyOneRefresh() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(storedSession("old", "refresh-old"))) { request ->
                    when (request.url.encodedPath) {
                        "/v1/auth/refresh" -> {
                            json(sessionJson("new", "refresh-new"))
                        }

                        else -> {
                            if (request.headers[HttpHeaders.Authorization] == "Bearer new") {
                                json("""{"id":"u-1","email":"a@b.ru","role":"user"}""")
                            } else {
                                problem(HttpStatusCode.Unauthorized, "token_invalid")
                            }
                        }
                    }
                }
            val results = (1..5).map { async { fixture.api.me() } }.awaitAll()
            results.forEach { assertIs<AuthResult.Success<MeResponse>>(it) }
            assertEquals(1, fixture.count("/v1/auth/refresh"))
            val meCalls = fixture.requests.filter { it.url.encodedPath == "/v1/me" }
            // The mock engine dispatches on real threads, so a call may start after the refresh
            // finished and go out with the new token directly. What matters: one refresh, every
            // call ends with the new token, and every rejected call is retried exactly once.
            val oldCalls = meCalls.count { it.headers[HttpHeaders.Authorization] == "Bearer old" }
            assertTrue(oldCalls in 1..5, "expected 1..5 calls with the old token, got $oldCalls")
            assertEquals(5, meCalls.count { it.headers[HttpHeaders.Authorization] == "Bearer new" })
            assertEquals(5 + oldCalls, meCalls.size)
            assertEquals("refresh-new", fixture.store.session?.refreshToken)
        }

    @Test
    fun refreshReusedSignsOutAndClearsStore() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(storedSession())) { request ->
                    if (request.url.encodedPath == "/v1/auth/refresh") {
                        problem(HttpStatusCode.Unauthorized, "refresh_reused")
                    } else {
                        problem(HttpStatusCode.Unauthorized, "token_invalid")
                    }
                }
            fixture.repository.restore()
            val result = fixture.api.me()
            assertEquals(AuthResult.Failure(AuthError.TokenInvalid), result)
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
        }

    @Test
    fun tokenInvalidOnRefreshSignsOut() =
        runTest {
            val fixture =
                AuthFixture(
                    InMemoryTokenStore(storedSession()),
                ) { problem(HttpStatusCode.Unauthorized, "token_invalid") }
            fixture.repository.restore()
            fixture.api.me()
            assertNull(fixture.store.session)
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
        }

    @Test
    fun networkErrorDuringRefreshKeepsSession() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(storedSession())) { request ->
                    if (request.url.encodedPath == "/v1/auth/refresh") {
                        error("offline")
                    } else {
                        problem(HttpStatusCode.Unauthorized, "token_invalid")
                    }
                }
            fixture.repository.restore()
            fixture.api.me()
            assertEquals("refresh-old", fixture.store.session?.refreshToken)
            assertEquals(SessionState.SignedIn(testUser), fixture.repository.currentUser.value)
        }

    @Test
    fun adminInvitesRoundTrip() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(storedSession())) { request ->
                    when (request.method) {
                        HttpMethod.Post -> {
                            json(
                                """{"id":"1","code":"ABCD-EFGH-JKMN","expires_at":"e","note":"n"}""",
                                HttpStatusCode.Created,
                            )
                        }

                        HttpMethod.Get -> {
                            json("""{"items":[],"next_cursor":"c2"}""")
                        }

                        else -> {
                            respond204()
                        }
                    }
                }
            val created = fixture.invitesApi.create(3, "n")
            assertEquals("ABCD-EFGH-JKMN", (created as AuthResult.Success).value.code)
            val list = fixture.invitesApi.list(10, "c1")
            assertEquals("c2", (list as AuthResult.Success).value.nextCursor)
            assertEquals(AuthResult.Success(Unit), fixture.invitesApi.revoke("1"))
            val get = fixture.requests.first { it.method == HttpMethod.Get }
            assertEquals("10", get.url.parameters["limit"])
            assertEquals("c1", get.url.parameters["cursor"])
            assertEquals("Bearer old", get.headers[HttpHeaders.Authorization])
            assertEquals(
                "/v1/admin/invites/1",
                fixture.requests
                    .last()
                    .url.encodedPath,
            )
        }

    @Test
    fun bearerIsNotSentToForeignHost() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore(storedSession())) { json("{}") }
            fixture.client.get("https://evil.test/v1/me")
            fixture.client.get("http://api.test/v1/me")
            fixture.client.get("https://api.test:8443/v1/me")
            fixture.client.get("https://api.test/v1/me")
            val headers = fixture.requests.map { it.headers[HttpHeaders.Authorization] }
            assertEquals(listOf(null, null, null, "Bearer old"), headers)
        }

    @Test
    fun noRetryWhenSessionChangedDuringRequest() =
        runTest {
            lateinit var fixture: AuthFixture
            fixture =
                AuthFixture(InMemoryTokenStore(storedSession())) {
                    fixture.sessions.startSession(SessionDto("other", "other-r", "bearer", 900, testUser))
                    problem(HttpStatusCode.Unauthorized, "token_invalid")
                }
            fixture.api.me()
            assertEquals(0, fixture.count("/v1/auth/refresh"))
            assertEquals(1, fixture.count("/v1/me"))
            assertEquals("other", fixture.store.session?.accessToken)
        }

    @Test
    fun nonReplayableBodyIsNotRetried() =
        runTest {
            val fixture =
                AuthFixture(
                    InMemoryTokenStore(storedSession()),
                ) { problem(HttpStatusCode.Unauthorized, "token_invalid") }
            fixture.client.post("https://api.test/v1/upload") { setBody(ByteReadChannel("payload")) }
            assertEquals(0, fixture.count("/v1/auth/refresh"))
            assertEquals(1, fixture.count("/v1/upload"))
        }

    @Test
    fun refreshFailureIsSharedWithWaiters() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(storedSession())) { request ->
                    if (request.url.encodedPath == "/v1/auth/refresh") {
                        problem(HttpStatusCode.InternalServerError, "boom")
                    } else {
                        problem(HttpStatusCode.Unauthorized, "token_invalid")
                    }
                }
            (1..5).map { async { fixture.api.me() } }.awaitAll()
            assertEquals(1, fixture.count("/v1/auth/refresh"))
            assertEquals("refresh-old", fixture.store.session?.refreshToken)
        }

    @Test
    fun loginAndRegisterHandOverToTheLocalDataGuardBeforeRequestingSync() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore()) { json(sessionJson("acc", "ref")) }

            assertIs<AuthResult.Success<User>>(fixture.repository.login("a@b.ru", "x"))
            assertEquals(listOf("onLogin(u-1)", "requestSync"), fixture.journal)
            assertEquals("acc", fixture.store.session?.accessToken)

            fixture.journal.clear()
            assertIs<AuthResult.Success<User>>(fixture.repository.register(goodCode, "a@b.ru", goodPassword))
            assertEquals(listOf("onLogin(u-1)", "requestSync"), fixture.journal)
        }

    @Test
    fun theGuardDecidesBeforeTheSessionStartsAndAFailureLeavesNoSession() =
        runTest {
            val fixture =
                AuthFixture(
                    InMemoryTokenStore(),
                    guardFailure = IllegalStateException("disk full"),
                ) { json(sessionJson("acc", "ref")) }

            val result = fixture.repository.login("a@b.ru", "x")

            assertIs<AuthResult.Failure>(result)
            assertNull(fixture.store.session, "no token may be kept without an ownership decision")
            assertEquals(SessionState.SignedOut, fixture.repository.currentUser.value)
            assertEquals(listOf("onLogin(u-1)"), fixture.journal, "no sync was requested")
        }

    @Test
    fun awaitRestoredSuspendsUntilRestoreHasFinishedEvenWhenItFails() =
        runTest {
            val fixture = AuthFixture(InMemoryTokenStore(storedSession())) { error("unused") }
            val waiter = async { fixture.repository.awaitRestored() }
            runCurrent()
            assertEquals(false, waiter.isCompleted)

            fixture.repository.restore()

            waiter.await()
            assertEquals(true, waiter.isCompleted)
        }

    @Test
    fun aLoginThatCannotPrepareLocalDataRevokesTheNewRefreshTokenBestEffort() =
        runTest {
            val fixture =
                AuthFixture(InMemoryTokenStore(), guardFailure = IllegalStateException("disk full")) { request ->
                    if (request.url.encodedPath == "/v1/auth/logout") respond204() else json(sessionJson("acc", "ref"))
                }

            fixture.repository.login("a@b.ru", "x")

            assertEquals(1, fixture.count("/v1/auth/logout"))
        }

    @Test
    fun aFailedLoginTouchesNothingAndLogoutOnlyWipesAndNeverSyncs() =
        runTest {
            val rejected =
                AuthFixture(InMemoryTokenStore()) { problem(HttpStatusCode.Unauthorized, "invalid_credentials") }
            rejected.repository.login("a@b.ru", "x")
            assertEquals(emptyList(), rejected.journal)

            val loggedIn = AuthFixture(InMemoryTokenStore(storedSession())) { respond204() }
            loggedIn.repository.restore()
            loggedIn.repository.logout()
            assertEquals(
                listOf("markWipePending", "onLogout"),
                loggedIn.journal,
                "sign-out wipes the local data, never starts a sync",
            )
        }
}

private fun MockRequestHandleScope.respond204() = respond("", HttpStatusCode.NoContent)

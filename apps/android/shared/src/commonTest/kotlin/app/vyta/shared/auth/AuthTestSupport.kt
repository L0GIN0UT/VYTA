package app.vyta.shared.auth

import app.vyta.shared.createHttpClient
import app.vyta.shared.sync.RecordingLocalDataGuard
import app.vyta.shared.sync.RecordingSyncScheduler
import app.vyta.shared.sync.SyncLock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

val testUser = User("u-1", "a@b.ru", "user")

fun storedSession(access: String = "old", refresh: String = "refresh-old") =
    StoredSession(access, 0L, refresh, testUser)

fun sessionJson(access: String, refresh: String) =
    """
    {"access_token":"$access","refresh_token":"$refresh","token_type":"bearer","expires_in":900,
     "user":{"id":"u-1","email":"a@b.ru","role":"user"}}
    """.trimIndent()

private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, jsonHeaders)

fun MockRequestHandleScope.problem(
    status: HttpStatusCode,
    code: String,
    retryAfter: String? = null,
): HttpResponseData {
    val headers =
        buildList {
            add(HttpHeaders.ContentType to listOf("application/problem+json"))
            retryAfter?.let { add(HttpHeaders.RetryAfter to listOf(it)) }
        }
    return respond(
        """{"title":"x","status":${status.value},"code":"$code"}""",
        status,
        headersOf(*headers.toTypedArray()),
    )
}

/** Wires client, API and manager the same way Koin does. */
class AuthFixture(
    val store: InMemoryTokenStore,
    /** Shared by [guard] and [scheduler] so tests can assert the order of their calls. */
    val journal: MutableList<String> = mutableListOf(),
    guardFailure: Exception? = null,
    val lock: SyncLock = SyncLock(),
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) {
    val requests = mutableListOf<HttpRequestData>()
    private val requestsLock = Mutex()
    private val config = ApiConfig("https://api.test")
    val client =
        createHttpClient(
            MockEngine { request ->
                requestsLock.withLock { requests += request }
                handler(request)
            },
            config,
        ) { sessions }
    val api: AuthApi = KtorAuthApi(client, config)
    val invitesApi: AdminInvitesApi = KtorAdminInvitesApi(client, config)

    val sessions: SessionManager = SessionManager(api, store)
    val guard = RecordingLocalDataGuard(journal, failure = guardFailure)
    val scheduler = RecordingSyncScheduler(journal)
    val repository: AuthRepository = DefaultAuthRepository(api, sessions, guard, scheduler, lock)

    fun count(path: String) = requests.count { it.url.encodedPath == path }
}

package app.vyta.shared.auth

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

private const val MILLIS = 1000L
private const val FAILURE_TTL_MILLIS = 5_000L

/**
 * Owns the persisted session and the observable [state]. Refresh is single-flight: a [Mutex] serialises refresh
 * attempts and a waiter that finds a token newer than the one that failed reuses it instead of refreshing again.
 */
class SessionManager(
    private val api: AuthApi,
    private val store: TokenStore,
    private val clock: Clock = Clock.System,
) {
    private val mutex = Mutex()
    private val generationCounter = MutableStateFlow(0L)
    private var lastFailure: RefreshFailure? = null

    /** Bumped on every startSession/clear so in-flight requests can detect that their session is gone. */
    val generation: Long get() = generationCounter.value

    private class RefreshFailure(
        val failedToken: String,
        val atMillis: Long,
    )

    private val _state = MutableStateFlow<SessionState>(SessionState.SignedOut)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Loads the persisted session into [state]; call once on app start. */
    suspend fun restore() {
        val stored = store.load()
        _state.value = stored?.let { SessionState.SignedIn(it.user) } ?: SessionState.SignedOut
    }

    suspend fun accessToken(): String? = store.load()?.accessToken

    suspend fun refreshToken(): String? = store.load()?.refreshToken

    suspend fun startSession(dto: SessionDto) {
        mutex.withLock {
            generationCounter.update { it + 1 }
            lastFailure = null
            persist(dto)
        }
    }

    /**
     * Swaps in a fresh session of the SAME user (a password change returns one). Checked under the same lock as
     * every other session change, so a sign-out that happened meanwhile is never overwritten. False if not installed.
     */
    suspend fun replaceIfSameUser(dto: SessionDto): Boolean =
        mutex.withLock {
            val current = _state.value
            if (current is SessionState.SignedIn && current.user.id == dto.user.id) {
                generationCounter.update { it + 1 }
                lastFailure = null
                persist(dto)
                true
            } else {
                false
            }
        }

    suspend fun clear() {
        mutex.withLock { wipe() }
    }

    /** Called after a 401 for [failedAccessToken]. Returns a usable access token or null if refresh failed. */
    suspend fun refreshAfterUnauthorized(failedAccessToken: String): String? =
        mutex.withLock {
            val current = store.load() ?: return@withLock null
            if (current.accessToken != failedAccessToken) return@withLock current.accessToken
            val now = clock.now().toEpochMilliseconds()
            lastFailure?.let {
                if (it.failedToken == failedAccessToken && now - it.atMillis < FAILURE_TTL_MILLIS) return@withLock null
            }
            when (val result = api.refresh(current.refreshToken)) {
                is AuthResult.Success -> {
                    persist(result.value)
                    result.value.accessToken
                }

                is AuthResult.Failure -> {
                    if (result.error.endsSession()) wipe()
                    lastFailure = RefreshFailure(failedAccessToken, now)
                    null
                }
            }
        }

    private fun AuthError.endsSession() =
        this == AuthError.TokenInvalid || this == AuthError.RefreshReused || this == AuthError.AccountDisabled

    private suspend fun persist(dto: SessionDto) {
        store.save(
            StoredSession(
                accessToken = dto.accessToken,
                accessExpiresAtMillis = clock.now().toEpochMilliseconds() + dto.expiresIn * MILLIS,
                refreshToken = dto.refreshToken,
                user = dto.user,
            ),
        )
        _state.value = SessionState.SignedIn(dto.user)
    }

    private suspend fun wipe() {
        generationCounter.update { it + 1 }
        store.clear()
        _state.value = SessionState.SignedOut
    }
}

private fun HttpRequestBuilder.isReplayable(): Boolean =
    body is OutgoingContent.NoContent || body is OutgoingContent.ByteArrayContent

private fun Url.sameOrigin(other: Url) =
    protocol == other.protocol && host.equals(other.host, true) && port == other.port

/**
 * Attaches the bearer token (only to [config]'s origin) and, on 401, refreshes (single-flight via
 * [SessionManager]) and retries once. No retry if the session changed meanwhile or the body cannot be replayed.
 * [sessions] is a provider so the client can be built before the manager (the manager depends on the API,
 * which depends on the client).
 */
fun HttpClient.installBearerRefresh(config: ApiConfig, sessions: () -> SessionManager) {
    val origin = Url(config.baseUrl)
    plugin(HttpSend).intercept { request ->
        if (request.attributes.contains(SkipAuthKey) || !request.url.build().sameOrigin(origin)) {
            return@intercept execute(request)
        }
        val manager = sessions()
        val generation = manager.generation
        val token = manager.accessToken()
        if (token != null) request.header(HttpHeaders.Authorization, "Bearer $token")
        val call = execute(request)
        if (token == null || call.response.status != HttpStatusCode.Unauthorized || !request.isReplayable()) {
            return@intercept call
        }
        val fresh = manager.refreshAfterUnauthorized(token) ?: return@intercept call
        if (manager.generation != generation) return@intercept call
        val retry = HttpRequestBuilder().takeFrom(request)
        retry.headers.remove(HttpHeaders.Authorization)
        retry.header(HttpHeaders.Authorization, "Bearer $fresh")
        execute(retry)
    }
}

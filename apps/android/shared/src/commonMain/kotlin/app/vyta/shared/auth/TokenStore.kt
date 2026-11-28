package app.vyta.shared.auth

import kotlinx.serialization.Serializable

/** Persisted session. Expiry is absolute epoch millis of the access token. */
@Serializable
data class StoredSession(
    val accessToken: String,
    val accessExpiresAtMillis: Long,
    val refreshToken: String,
    val user: User,
) {
    override fun toString() = "StoredSession(user=$user, tokens=<redacted>)"
}

/** Secure storage for the session. Implementations must encrypt at rest. */
interface TokenStore {
    suspend fun save(session: StoredSession)

    /** Returns null when nothing is stored or the stored blob is unreadable. */
    suspend fun load(): StoredSession?

    suspend fun clear()
}

package app.vyta.shared.auth

sealed interface SessionState {
    data object SignedOut : SessionState

    data class SignedIn(
        val user: User,
    ) : SessionState
}

/** Single-use token that carries a verified e-mail code to the last step of registration or password reset. */
data class VerifiedToken(
    val value: String,
    val expiresInSeconds: Long,
) {
    override fun toString() = "VerifiedToken(<redacted>)"
}

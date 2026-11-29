package app.vyta.shared.auth

sealed interface SessionState {
    data object SignedOut : SessionState

    data class SignedIn(
        val user: User,
    ) : SessionState
}

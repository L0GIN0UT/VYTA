package app.vyta.shared.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Scriptable [AuthRepository]: [restore] publishes [storedSession]; tests flip [state] to simulate login/logout. */
class FakeAuthRepository(
    private val storedSession: SessionState = SessionState.SignedOut,
    private val restoreFailure: Exception? = null,
) : AuthRepository {
    val state = MutableStateFlow<SessionState>(SessionState.SignedOut)
    private val restored = CompletableDeferred<Unit>()
    val journal = mutableListOf<String>()

    override val currentUser: StateFlow<SessionState> get() = state

    override suspend fun restore() {
        journal += "restore"
        try {
            restoreFailure?.let { throw it }
            state.value = storedSession
        } finally {
            restored.complete(Unit)
        }
    }

    override suspend fun awaitRestored() = restored.await()

    override suspend fun register(
        inviteCode: String,
        email: String,
        password: String,
    ): AuthResult<User> = AuthResult.Failure(AuthError.Network)

    override suspend fun login(email: String, password: String): AuthResult<User> =
        AuthResult.Failure(AuthError.Network)

    override suspend fun logout() {
        state.value = SessionState.SignedOut
    }
}

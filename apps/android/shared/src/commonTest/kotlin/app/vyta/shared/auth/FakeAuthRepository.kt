package app.vyta.shared.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Scriptable [AuthRepository]: [restore] publishes [storedSession]; tests flip [state] to simulate login/logout.
 * Every e-mail-code and login call answers with the matching `...Result` property (network failure by default) and
 * is recorded in [calls] as a short text without secrets.
 */
class FakeAuthRepository(
    private val storedSession: SessionState = SessionState.SignedOut,
    private val restoreFailure: Exception? = null,
) : AuthRepository {
    val state = MutableStateFlow<SessionState>(SessionState.SignedOut)
    private val restored = CompletableDeferred<Unit>()
    val journal = mutableListOf<String>()
    val calls = mutableListOf<String>()

    var registerStartResult: AuthResult<Unit> = AuthResult.Failure(AuthError.Network)
    var registerVerifyResult: AuthResult<VerifiedToken> = AuthResult.Failure(AuthError.Network)
    var registerCompleteResult: AuthResult<User> = AuthResult.Failure(AuthError.Network)
    var passwordForgotResult: AuthResult<Unit> = AuthResult.Failure(AuthError.Network)
    var passwordVerifyResult: AuthResult<VerifiedToken> = AuthResult.Failure(AuthError.Network)
    var passwordResetResult: AuthResult<Unit> = AuthResult.Failure(AuthError.Network)
    var loginResult: AuthResult<User> = AuthResult.Failure(AuthError.Network)

    /** When set, the call suspends until the gate is completed: lets a test answer "late". */
    var registerStartGate: CompletableDeferred<Unit>? = null
    var registerVerifyGate: CompletableDeferred<Unit>? = null

    /** Passwords received by the last [registerComplete], [passwordReset] and [login]; tests may assert on them. */
    var lastPassword: String? = null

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

    override suspend fun registerStart(inviteCode: String, email: String): AuthResult<Unit> {
        calls += "registerStart($inviteCode,$email)"
        registerStartGate?.await()
        return registerStartResult
    }

    override suspend fun registerVerify(email: String, code: String): AuthResult<VerifiedToken> {
        calls += "registerVerify($email,$code)"
        registerVerifyGate?.await()
        return registerVerifyResult
    }

    override suspend fun registerComplete(token: VerifiedToken, password: String): AuthResult<User> {
        calls += "registerComplete"
        lastPassword = password
        return registerCompleteResult.also {
            if (it is AuthResult.Success) {
                state.value =
                    SessionState.SignedIn(
                        it.value,
                    )
            }
        }
    }

    override suspend fun passwordForgot(email: String): AuthResult<Unit> {
        calls += "passwordForgot($email)"
        return passwordForgotResult
    }

    override suspend fun passwordVerify(email: String, code: String): AuthResult<VerifiedToken> {
        calls += "passwordVerify($email,$code)"
        return passwordVerifyResult
    }

    override suspend fun passwordReset(token: VerifiedToken, newPassword: String): AuthResult<Unit> {
        calls += "passwordReset"
        lastPassword = newPassword
        return passwordResetResult
    }

    override suspend fun login(email: String, password: String): AuthResult<User> {
        calls += "login($email)"
        lastPassword = password
        return loginResult.also { if (it is AuthResult.Success) state.value = SessionState.SignedIn(it.value) }
    }

    override suspend fun logout() {
        calls += "logout"
        state.value = SessionState.SignedOut
    }
}

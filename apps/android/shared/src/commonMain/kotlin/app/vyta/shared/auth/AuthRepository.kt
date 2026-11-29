package app.vyta.shared.auth

import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.sync.SyncLock
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface AuthRepository {
    val currentUser: StateFlow<SessionState>

    /** Loads the persisted session into [currentUser]; call once on app start. */
    suspend fun restore()

    /** Suspends until [restore] has finished (successfully or not); background work waits for it. */
    suspend fun awaitRestored()

    /** Step 1 of registration: sends a 6-digit code to [email]. Succeeds the same way for a taken address. */
    suspend fun registerStart(inviteCode: String, email: String): AuthResult<Unit>

    /** Step 2: trades the mailed code for a one-time token that [registerComplete] needs. */
    suspend fun registerVerify(email: String, code: String): AuthResult<VerifiedToken>

    /** Step 3: creates the account with the chosen password and signs in. */
    suspend fun registerComplete(token: VerifiedToken, password: String): AuthResult<User>

    /** Sends a recovery code if the address has an account; always succeeds, so addresses cannot be probed. */
    suspend fun passwordForgot(email: String): AuthResult<Unit>

    suspend fun passwordVerify(email: String, code: String): AuthResult<VerifiedToken>

    /** All sessions are revoked server-side; the user signs in again with the new password. */
    suspend fun passwordReset(token: VerifiedToken, newPassword: String): AuthResult<Unit>

    suspend fun login(email: String, password: String): AuthResult<User>

    /** Always clears the local session and the local data, even if the network call fails. */
    suspend fun logout()
}

/**
 * After every successful login/registration the local data guard decides whether the local database belongs
 * to this user (adopt, keep or wipe) BEFORE the session starts, and only then is a sync requested, so no
 * push can mix two accounts. Both steps wait for a running sync of the previous session ([SyncLock]).
 */
// LongParameterList: injected collaborators; TooManyFunctions: one method per auth endpoint of the contract.
@Suppress("LongParameterList", "TooManyFunctions")
class DefaultAuthRepository(
    private val api: AuthApi,
    private val sessions: SessionManager,
    private val guard: LocalDataGuard,
    private val syncScheduler: SyncScheduler,
    private val syncLock: SyncLock,
    private val logger: SyncLogger? = null,
    // The revoke timeout must run on a real clock: under a test scheduler a virtual-time timeout would
    // fire before an HTTP engine running on real threads could answer.
    private val revokeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AuthRepository {
    override val currentUser: StateFlow<SessionState> get() = sessions.state

    private val restored = CompletableDeferred<Unit>()

    override suspend fun restore() {
        try {
            sessions.restore()
        } finally {
            restored.complete(Unit)
        }
    }

    override suspend fun awaitRestored() = restored.await()

    override suspend fun registerStart(inviteCode: String, email: String): AuthResult<Unit> {
        val code = InviteCode.normalize(inviteCode)
        val mail = AuthValidation.normalizeEmail(email)
        return when {
            !InviteCode.isValid(code) -> AuthResult.Failure(AuthError.InviteInvalid)
            !AuthValidation.isValidEmail(mail) -> AuthResult.Failure(AuthError.InvalidEmail)
            else -> api.registerStart(RegisterStartRequest(code, mail))
        }
    }

    override suspend fun registerVerify(email: String, code: String): AuthResult<VerifiedToken> =
        verified(email, code) { mail, digits ->
            when (val result = api.registerVerify(VerifyCodeRequest(mail, digits))) {
                is AuthResult.Success -> {
                    AuthResult.Success(VerifiedToken(result.value.registrationToken, result.value.expiresInSeconds))
                }

                is AuthResult.Failure -> {
                    result
                }
            }
        }

    override suspend fun registerComplete(token: VerifiedToken, password: String): AuthResult<User> =
        if (!AuthValidation.isValidNewPassword(password)) {
            AuthResult.Failure(AuthError.WeakPassword)
        } else {
            establish(api.registerComplete(RegisterCompleteRequest(token.value, password)))
        }

    override suspend fun passwordForgot(email: String): AuthResult<Unit> {
        val mail = AuthValidation.normalizeEmail(email)
        return if (AuthValidation.isValidEmail(mail)) {
            api.passwordForgot(ForgotPasswordRequest(mail))
        } else {
            AuthResult.Failure(AuthError.InvalidEmail)
        }
    }

    override suspend fun passwordVerify(email: String, code: String): AuthResult<VerifiedToken> =
        verified(email, code) { mail, digits ->
            when (val result = api.passwordVerify(VerifyCodeRequest(mail, digits))) {
                is AuthResult.Success -> {
                    AuthResult.Success(VerifiedToken(result.value.resetToken, result.value.expiresInSeconds))
                }

                is AuthResult.Failure -> {
                    result
                }
            }
        }

    override suspend fun passwordReset(token: VerifiedToken, newPassword: String): AuthResult<Unit> =
        if (AuthValidation.isValidNewPassword(newPassword)) {
            api.passwordReset(ResetPasswordRequest(token.value, newPassword))
        } else {
            AuthResult.Failure(AuthError.WeakPassword)
        }

    /** A malformed address or code never costs a network call (and never an attempt on the server). */
    private suspend inline fun verified(
        email: String,
        code: String,
        call: (mail: String, digits: String) -> AuthResult<VerifiedToken>,
    ): AuthResult<VerifiedToken> {
        val mail = AuthValidation.normalizeEmail(email)
        return when {
            !AuthValidation.isValidEmail(mail) -> AuthResult.Failure(AuthError.InvalidEmail)
            !AuthValidation.isValidCode(code) -> AuthResult.Failure(AuthError.CodeInvalid)
            else -> call(mail, code)
        }
    }

    override suspend fun login(email: String, password: String): AuthResult<User> {
        val mail = AuthValidation.normalizeEmail(email)
        val rejected =
            when {
                !AuthValidation.isValidEmail(mail) -> AuthError.InvalidEmail
                password.isEmpty() || password.length > AuthValidation.PASSWORD_MAX -> AuthError.InvalidCredentials
                else -> null
            }
        if (rejected != null) return AuthResult.Failure(rejected)
        return establish(api.login(LoginRequest(mail, password)))
    }

    override suspend fun logout() {
        val refresh = sessions.refreshToken()
        // Before the session goes: if the process dies right after, the next start still finds the marker.
        guarded("sign-out marker failed") { guard.markWipePending() }
        sessions.clear()
        wipeLocalData()
        if (refresh != null) revoke(refresh)
    }

    /** Waits for a sync of the old session to stop, then takes the synced data off the phone (offline too). */
    private suspend fun wipeLocalData() {
        syncLock.exclusive { guarded("sign-out wipe failed") { guard.onLogout() } }
    }

    /**
     * Sign-out must complete whatever the local database does. A failure is logged by class name only; the guard's
     * "wipe pending" marker makes the next start and the next login repeat the wipe.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(failure: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger?.warn("$failure: ${e::class.simpleName}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun establish(result: AuthResult<SessionDto>): AuthResult<User> =
        when (result) {
            is AuthResult.Success -> {
                val session = result.value
                val prepared =
                    syncLock.exclusive {
                        try {
                            guard.onLogin(session.user.id)
                            sessions.startSession(session)
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (ignored: Exception) {
                            // Without a clean ownership decision no session may exist: it could sync foreign data.
                            sessions.clear()
                            revoke(session.refreshToken)
                            false
                        }
                    }
                if (prepared) {
                    syncScheduler.requestSync()
                    AuthResult.Success(session.user)
                } else {
                    AuthResult.Failure(AuthError.Unknown(null, LOCAL_DATA_FAILURE))
                }
            }

            is AuthResult.Failure -> {
                result
            }
        }

    /** Best effort and short: the local session is already gone, the server-side revoke must not hang the UI. */
    private suspend fun revoke(refreshToken: String) {
        withContext(NonCancellable + revokeDispatcher) {
            withTimeoutOrNull(REVOKE_TIMEOUT_MILLIS) { api.logout(refreshToken) }
        }
    }

    private companion object {
        const val REVOKE_TIMEOUT_MILLIS = 5_000L
        const val LOCAL_DATA_FAILURE = "local_data"
    }
}

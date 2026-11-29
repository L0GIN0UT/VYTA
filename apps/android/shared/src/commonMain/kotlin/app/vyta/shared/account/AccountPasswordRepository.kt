package app.vyta.shared.account

import app.vyta.shared.auth.AuthApi
import app.vyta.shared.auth.AuthValidation
import app.vyta.shared.auth.SessionDto
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.sync.SyncLock
import app.vyta.shared.sync.SyncScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Number of digits of the e-mailed confirmation code. */
const val PASSWORD_CODE_LENGTH = 6

/**
 * Password change of the signed-in account, in the two flavours of the contract: with the current password
 * (`start` then `complete`) and without it (`forgotStart` then `completeForgot`). Both finish with a fresh session
 * for this device, because the server revokes every other one.
 */
interface AccountPasswordRepository {
    suspend fun startChange(currentPassword: String): PasswordResult<Unit>

    suspend fun completeChange(code: String, newPassword: String): PasswordResult<Unit>

    suspend fun startForgot(): PasswordResult<Unit>

    suspend fun completeForgot(code: String, newPassword: String): PasswordResult<Unit>
}

/**
 * Validates input locally (bounds, no request for a hopeless call), then installs the fresh session on success. It is
 * installed under the sync lock like a login and only for the same, still signed-in user: if the user signed out
 * meanwhile (or the answer is for someone else) the new refresh token is revoked at once instead of kept.
 */
class DefaultAccountPasswordRepository(
    private val api: AccountPasswordApi,
    private val sessions: SessionManager,
    private val authApi: AuthApi,
    private val syncLock: SyncLock,
    private val scheduler: SyncScheduler,
    // The revoke timeout must run on a real clock (as in DefaultAuthRepository): under a test scheduler a
    // virtual-time timeout would fire before an HTTP engine on real threads could answer.
    private val revokeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccountPasswordRepository {
    override suspend fun startChange(currentPassword: String): PasswordResult<Unit> =
        if (currentPassword.isEmpty() || currentPassword.length > AuthValidation.PASSWORD_MAX) {
            PasswordResult.Failure(PasswordError.WrongCurrentPassword)
        } else {
            api.start(currentPassword)
        }

    override suspend fun completeChange(code: String, newPassword: String): PasswordResult<Unit> =
        rejectedLocally(code, newPassword) ?: installed(api.complete(code, newPassword))

    override suspend fun startForgot(): PasswordResult<Unit> = api.forgotStart()

    override suspend fun completeForgot(code: String, newPassword: String): PasswordResult<Unit> =
        rejectedLocally(code, newPassword) ?: installed(api.completeForgot(code, newPassword))

    private fun rejectedLocally(code: String, newPassword: String): PasswordResult.Failure? =
        when {
            code.length != PASSWORD_CODE_LENGTH || !code.all { it in '0'..'9' } -> {
                PasswordResult.Failure(PasswordError.CodeInvalid)
            }

            !AuthValidation.isValidNewPassword(newPassword) -> {
                PasswordResult.Failure(PasswordError.WeakPassword)
            }

            else -> {
                null
            }
        }

    private suspend fun installed(result: PasswordResult<SessionDto>): PasswordResult<Unit> =
        when (result) {
            is PasswordResult.Failure -> {
                result
            }

            is PasswordResult.Success -> {
                val session = result.value
                // A request that got a 401 just before this swap may still refresh with the old, now revoked
                // refresh token: that fails with token_invalid and ends the session. The password change itself
                // has succeeded then; the user simply signs in again, which is safe.
                if (syncLock.exclusive { sessions.replaceIfSameUser(session) }) {
                    scheduler.requestSync()
                    PasswordResult.Success(Unit)
                } else {
                    revokeUnused(session.refreshToken)
                    PasswordResult.Failure(PasswordError.Unknown(null, SESSION_MISMATCH))
                }
            }
        }

    /** Best effort and short: a refresh token nobody will use must not stay valid on the server. */
    private suspend fun revokeUnused(refreshToken: String) {
        withContext(NonCancellable + revokeDispatcher) {
            withTimeoutOrNull(REVOKE_TIMEOUT_MILLIS) { authApi.logout(refreshToken) }
        }
    }

    private companion object {
        const val SESSION_MISMATCH = "session_mismatch"
        const val REVOKE_TIMEOUT_MILLIS = 5_000L
    }
}

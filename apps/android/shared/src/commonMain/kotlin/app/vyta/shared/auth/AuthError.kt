package app.vyta.shared.auth

sealed interface AuthError {
    data object InvalidCredentials : AuthError

    data object InviteInvalid : AuthError

    data object EmailTaken : AuthError

    data object WeakPassword : AuthError

    /** Email failed local or server (validation_error) format validation. */
    data object InvalidEmail : AuthError

    data object AccountDisabled : AuthError

    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : AuthError

    data object TokenInvalid : AuthError

    data object RefreshReused : AuthError

    data object Forbidden : AuthError

    data object NotFound : AuthError

    data object Network : AuthError

    data class Unknown(
        val status: Int?,
        val code: String?,
    ) : AuthError
}

sealed interface AuthResult<out T> {
    data class Success<T>(
        val value: T,
    ) : AuthResult<T>

    data class Failure(
        val error: AuthError,
    ) : AuthResult<Nothing>
}

private const val STATUS_FORBIDDEN = 403
private const val STATUS_NOT_FOUND = 404
private const val STATUS_RATE_LIMITED = 429

private val codeErrors: Map<String, AuthError> =
    mapOf(
        "invalid_credentials" to AuthError.InvalidCredentials,
        "invite_invalid" to AuthError.InviteInvalid,
        "email_taken" to AuthError.EmailTaken,
        "weak_password" to AuthError.WeakPassword,
        "validation_error" to AuthError.InvalidEmail,
        "account_disabled" to AuthError.AccountDisabled,
        "token_invalid" to AuthError.TokenInvalid,
        "refresh_reused" to AuthError.RefreshReused,
        "forbidden" to AuthError.Forbidden,
    )

/** Maps a problem `code` (falling back to the HTTP status) to a typed error. */
fun mapProblem(
    status: Int,
    code: String?,
    retryAfterSeconds: Long? = null,
): AuthError =
    when {
        code == "rate_limited" || status == STATUS_RATE_LIMITED -> AuthError.RateLimited(retryAfterSeconds)
        code != null && code in codeErrors -> codeErrors.getValue(code)
        status == STATUS_FORBIDDEN -> AuthError.Forbidden
        status == STATUS_NOT_FOUND -> AuthError.NotFound
        else -> AuthError.Unknown(status, code)
    }

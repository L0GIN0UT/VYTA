package app.vyta.shared.account

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.ProblemCall
import app.vyta.shared.auth.SessionDto
import app.vyta.shared.auth.callProblem
import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Why a password change step failed. The server answers with a problem `code`; the UI maps these to Russian text.
 * A wrong or expired code is one answer on purpose (the server does not reveal which), so the client counts
 * attempts itself.
 */
sealed interface PasswordError {
    /** `403 invalid_password`: the current password of the account was wrong. */
    data object WrongCurrentPassword : PasswordError

    /** `400 code_invalid`: the code is wrong, expired or already used. */
    data object CodeInvalid : PasswordError

    data object WeakPassword : PasswordError

    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : PasswordError

    /** The access token could not be refreshed; the session is gone and the app returns to sign-in by itself. */
    data object SessionExpired : PasswordError

    data object Network : PasswordError

    data class Unknown(
        val status: Int?,
        val code: String?,
    ) : PasswordError
}

sealed interface PasswordResult<out T> {
    data class Success<T>(
        val value: T,
    ) : PasswordResult<T>

    data class Failure(
        val error: PasswordError,
    ) : PasswordResult<Nothing>
}

/** Wire calls of the `/v1/me/password` endpoints (auth contract v1); every call needs the session bearer token. */
interface AccountPasswordApi {
    /** Mails a code to the account address after the current password was checked. */
    suspend fun start(currentPassword: String): PasswordResult<Unit>

    suspend fun complete(code: String, newPassword: String): PasswordResult<SessionDto>

    /** "Не помню текущий пароль": mails a code without asking for the current password. */
    suspend fun forgotStart(): PasswordResult<Unit>

    suspend fun completeForgot(code: String, newPassword: String): PasswordResult<SessionDto>
}

@Serializable
private data class StartRequest(
    @SerialName("current_password") val currentPassword: String,
) {
    override fun toString() = "StartRequest(<redacted>)"
}

@Serializable
private data class CompleteRequest(
    val code: String,
    @SerialName("new_password") val newPassword: String,
) {
    override fun toString() = "CompleteRequest(<redacted>)"
}

@Serializable
private class EmptyRequest

private const val STATUS_UNAUTHORIZED = 401
private const val STATUS_RATE_LIMITED = 429
private const val STATUS_UNPROCESSABLE = 422

private const val CODE_INVALID_PASSWORD = "invalid_password"
private const val CODE_CODE_INVALID = "code_invalid"
private const val CODE_WEAK_PASSWORD = "weak_password"
private const val CODE_RATE_LIMITED = "rate_limited"
private const val CODE_COOLDOWN = "code_cooldown"

/** Maps a problem response to a typed error; the status is the fallback when the `code` is missing or new. */
internal fun mapPasswordProblem(
    status: Int,
    code: String?,
    retryAfterSeconds: Long?,
): PasswordError =
    when {
        status == STATUS_UNAUTHORIZED -> {
            PasswordError.SessionExpired
        }

        code == CODE_INVALID_PASSWORD -> {
            PasswordError.WrongCurrentPassword
        }

        code == CODE_CODE_INVALID -> {
            PasswordError.CodeInvalid
        }

        code == CODE_WEAK_PASSWORD -> {
            PasswordError.WeakPassword
        }

        code == CODE_RATE_LIMITED || code == CODE_COOLDOWN || status == STATUS_RATE_LIMITED -> {
            PasswordError.RateLimited(retryAfterSeconds)
        }

        status == STATUS_UNPROCESSABLE && code == null -> {
            PasswordError.WeakPassword
        }

        else -> {
            PasswordError.Unknown(status, code)
        }
    }

class KtorAccountPasswordApi(
    private val client: HttpClient,
    private val config: ApiConfig,
) : AccountPasswordApi {
    override suspend fun start(currentPassword: String): PasswordResult<Unit> =
        post<Unit, StartRequest>("/v1/me/password/start", StartRequest(currentPassword))

    override suspend fun complete(code: String, newPassword: String): PasswordResult<SessionDto> =
        post("/v1/me/password/complete", CompleteRequest(code, newPassword))

    override suspend fun forgotStart(): PasswordResult<Unit> =
        post<Unit, EmptyRequest>("/v1/me/password/forgot-start", EmptyRequest())

    override suspend fun completeForgot(code: String, newPassword: String): PasswordResult<SessionDto> =
        post("/v1/me/password/complete-forgot", CompleteRequest(code, newPassword))

    private suspend inline fun <reified T, reified B : Any> post(path: String, payload: B): PasswordResult<T> =
        when (
            val call =
                client.callProblem<T> {
                    method = HttpMethod.Post
                    url(config.url(path))
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
        ) {
            is ProblemCall.Success -> {
                PasswordResult.Success(call.value)
            }

            is ProblemCall.Problem -> {
                PasswordResult.Failure(mapPasswordProblem(call.status, call.code, call.retryAfterSeconds))
            }

            is ProblemCall.Malformed -> {
                PasswordResult.Failure(PasswordError.Unknown(null, call.reason))
            }

            ProblemCall.Network -> {
                PasswordResult.Failure(PasswordError.Network)
            }
        }
}

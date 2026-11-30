package app.vyta.shared.account

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.ProblemCall
import app.vyta.shared.auth.callProblem
import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

/** What the user takes out of the app: one JSON with everything, or CSV tables that open in a spreadsheet. */
enum class ExportFormat { JSON, CSV }

/** A downloaded export file, ready to hand to the system share sheet. */
class ExportFile(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
)

/** Why an export or a deletion failed; the UI maps these to Russian text. */
sealed interface AccountDataError {
    data object Network : AccountDataError

    /** The export stream ended without its closing marker: the file must not be offered as complete. */
    data object Incomplete : AccountDataError

    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : AccountDataError

    data object SessionExpired : AccountDataError

    /** `403 invalid_password`: the account password given for the deletion was wrong. */
    data object WrongPassword : AccountDataError

    /** `409 last_admin`: the last administrator cannot delete the account. */
    data object LastAdmin : AccountDataError

    /** `503`: the server could not take the locks now; nothing was deleted. */
    data object Unavailable : AccountDataError

    data class Unknown(
        val status: Int?,
        val code: String?,
    ) : AccountDataError
}

sealed interface AccountDataResult<out T> {
    data class Success<T>(
        val value: T,
    ) : AccountDataResult<T>

    data class Failure(
        val error: AccountDataError,
    ) : AccountDataResult<Nothing>
}

/** Wire calls of `GET /v1/me/export` and `POST /v1/me/delete` (docs/api/account.md); both need the bearer token. */
interface AccountDataApi {
    /** One CSV dataset (`diary` or `water`) or the whole JSON export, as raw bytes. */
    suspend fun download(format: ExportFormat, dataset: String?): AccountDataResult<ByteArray>

    suspend fun deleteAccount(password: String): AccountDataResult<Unit>
}

@Serializable
private data class DeleteRequest(
    val password: String,
) {
    override fun toString() = "DeleteRequest(<redacted>)"
}

private const val STATUS_UNAUTHORIZED = 401
private const val STATUS_RATE_LIMITED = 429
private const val STATUS_CONFLICT = 409
private const val STATUS_FORBIDDEN = 403
private const val STATUS_UNAVAILABLE = 503
private const val CODE_INVALID_PASSWORD = "invalid_password"
private const val CODE_LAST_ADMIN = "last_admin"

/** Maps a problem response to a typed error; the status is the fallback when the `code` is missing. */
internal fun mapAccountDataProblem(
    status: Int,
    code: String?,
    retryAfterSeconds: Long?,
): AccountDataError =
    when {
        status == STATUS_UNAUTHORIZED -> AccountDataError.SessionExpired
        status == STATUS_FORBIDDEN && code == CODE_INVALID_PASSWORD -> AccountDataError.WrongPassword
        status == STATUS_CONFLICT && code == CODE_LAST_ADMIN -> AccountDataError.LastAdmin
        status == STATUS_RATE_LIMITED -> AccountDataError.RateLimited(retryAfterSeconds)
        status == STATUS_UNAVAILABLE -> AccountDataError.Unavailable
        else -> AccountDataError.Unknown(status, code)
    }

class KtorAccountDataApi(
    private val client: HttpClient,
    private val config: ApiConfig,
) : AccountDataApi {
    override suspend fun download(format: ExportFormat, dataset: String?): AccountDataResult<ByteArray> =
        result(
            client.callProblem<ByteArray> {
                method = HttpMethod.Get
                url(config.url("/v1/me/export"))
                parameter("format", format.name.lowercase())
                if (dataset != null) parameter("dataset", dataset)
            },
        )

    override suspend fun deleteAccount(password: String): AccountDataResult<Unit> =
        result(
            client.callProblem<Unit> {
                method = HttpMethod.Post
                url(config.url("/v1/me/delete"))
                contentType(ContentType.Application.Json)
                setBody(DeleteRequest(password))
            },
        )

    private fun <T> result(call: ProblemCall<T>): AccountDataResult<T> =
        when (call) {
            is ProblemCall.Success -> {
                AccountDataResult.Success(call.value)
            }

            is ProblemCall.Problem -> {
                AccountDataResult.Failure(mapAccountDataProblem(call.status, call.code, call.retryAfterSeconds))
            }

            is ProblemCall.Malformed -> {
                AccountDataResult.Failure(AccountDataError.Unknown(null, call.reason))
            }

            ProblemCall.Network -> {
                AccountDataResult.Failure(AccountDataError.Network)
            }
        }
}

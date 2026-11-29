package app.vyta.shared.sync

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.ProblemDetails
import app.vyta.shared.db.VytaJson
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readString
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlin.time.Clock

interface SyncApi {
    suspend fun push(ops: List<PushOpDto>): SyncResult<PushResponse>

    /** [cursor] null starts from the beginning of the user's history. */
    suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse>
}

/**
 * Uses the app [HttpClient] (bearer token + single refresh retry are installed on it). The body is pre-encoded
 * as [TextContent] so that the retry after a token refresh can replay it.
 */
class KtorSyncApi(
    private val client: HttpClient,
    private val config: ApiConfig,
    private val logger: SyncLogger,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : SyncApi {
    override suspend fun push(ops: List<PushOpDto>): SyncResult<PushResponse> =
        execute(PushResponse.serializer()) {
            method = HttpMethod.Post
            url(config.url("/v1/sync/push"))
            setBody(
                TextContent(
                    VytaJson.encodeToString(PushRequest.serializer(), PushRequest(ops)),
                    ContentType.Application.Json,
                ),
            )
        }

    override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> =
        execute(PullResponse.serializer()) {
            method = HttpMethod.Get
            url(config.url("/v1/sync/pull"))
            if (cursor != null) parameter("cursor", cursor)
            parameter("limit", limit)
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> execute(serializer: KSerializer<T>, block: HttpRequestBuilder.() -> Unit): SyncResult<T> =
        try {
            val response = client.request(HttpRequestBuilder().apply(block))
            if (response.status.isSuccess()) {
                SyncResult.Success(VytaJson.decodeFromString(serializer, response.bodyAsText()))
            } else {
                SyncResult.Failure(response.toSyncError(nowMillis()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            SyncResult.Failure(SyncError.Protocol("undecodable response: ${e::class.simpleName}"))
        } catch (e: IllegalArgumentException) {
            SyncResult.Failure(SyncError.Protocol("undecodable response: ${e::class.simpleName}"))
        } catch (e: Exception) {
            logger.warn("sync request failed: ${e::class.simpleName}")
            SyncResult.Failure(SyncError.Network)
        }
}

private const val MAX_PROBLEM_BYTES = 8 * 1024L

/**
 * Only an `application/problem+json` body is trusted to carry one of our error codes; anything else (a proxy
 * page, a redirect body) is read as nothing and therefore never leads to dead-lettering. The body is capped.
 */
private suspend fun HttpResponse.toSyncError(nowMillis: Long): SyncError {
    val isProblem = contentType()?.match(ContentType.Application.ProblemJson) == true
    val code =
        if (isProblem) {
            runCatching {
                val text = bodyAsChannel().readBuffer(MAX_PROBLEM_BYTES).readString()
                VytaJson.decodeFromString(ProblemDetails.serializer(), text).code
            }.getOrNull()
        } else {
            null
        }
    return mapSyncProblem(status.value, code, parseRetryAfter(headers[HttpHeaders.RetryAfter], nowMillis))
}

private const val MILLIS_PER_SECOND = 1000L

/** `Retry-After` is either delta-seconds or an HTTP-date; null when absent or unparseable. Never negative. */
fun parseRetryAfter(value: String?, nowMillis: Long): Long? {
    val text = value?.trim().orEmpty()
    return text.toLongOrNull()?.coerceAtLeast(0)
        ?: runCatching { (text.fromHttpToGmtDate().timestamp - nowMillis) / MILLIS_PER_SECOND }
            .getOrNull()
            ?.coerceAtLeast(0)
}

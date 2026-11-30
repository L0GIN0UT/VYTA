package app.vyta.shared.catalog

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.db.VytaJson
import app.vyta.shared.sync.parseRetryAfter
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock

/** Answer of `GET /v1/foods/by-gtin/{gtin}`. */
sealed interface GtinAnswer {
    /** [etag] is sent back as `If-None-Match` to revalidate cheaply. */
    data class Found(
        val food: CatalogFoodDto,
        val etag: String?,
    ) : GtinAnswer

    /** `304`: the cached copy is still current. */
    data object NotModified : GtinAnswer

    /** A draft to confirm in the manual form; never cached and never loggable as a food. */
    data class NeedsReview(
        val draft: NeedsReviewDto,
    ) : GtinAnswer

    /** `404 food_not_found`: unknown everywhere, or a code that is not a product. */
    data object NotFound : GtinAnswer
}

sealed interface CatalogError {
    /** Transport failure: offline, timeout, DNS. */
    data object Network : CatalogError

    data object Unauthorized : CatalogError

    /** `429 rate_limited`. */
    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : CatalogError

    /** `503 upstream_unavailable` (Open Food Facts down) or another server failure: try again later. */
    data class Unavailable(
        val retryAfterSeconds: Long?,
    ) : CatalogError

    /** `422`: the request itself was malformed (bad code, query or cursor); retrying will not help. */
    data object Rejected : CatalogError

    data class Protocol(
        val reason: String,
    ) : CatalogError
}

sealed interface CatalogResult<out T> {
    data class Success<T>(
        val value: T,
    ) : CatalogResult<T>

    data class Failure(
        val error: CatalogError,
    ) : CatalogResult<Nothing>
}

interface CatalogApi {
    /** [gtin14] is the zero-padded code; [etag] of a cached copy makes the answer `NotModified` when unchanged. */
    suspend fun byGtin(gtin14: String, etag: String? = null): CatalogResult<GtinAnswer>

    /** 1..100 ids per call; foods the caller cannot see come back in `missing`. */
    suspend fun byIds(ids: List<String>): CatalogResult<FoodsByIdsDto>

    suspend fun search(
        query: String,
        limit: Int,
        cursor: String? = null,
    ): CatalogResult<FoodSearchDto>
}

/** Uses the app [HttpClient] (bearer token and the single refresh retry are installed on it). */
class KtorCatalogApi(
    private val client: HttpClient,
    private val config: ApiConfig,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : CatalogApi {
    override suspend fun byGtin(gtin14: String, etag: String?): CatalogResult<GtinAnswer> =
        call(
            build = {
                method = HttpMethod.Get
                url(config.url("/v1/foods/by-gtin/${gtin14.encodeURLPathPart()}"))
                if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
            },
            onSuccess = { response -> decodeGtin(response) },
            onStatus = { status ->
                when (status) {
                    HttpStatusCode.NotModified -> CatalogResult.Success(GtinAnswer.NotModified)
                    HttpStatusCode.NotFound -> CatalogResult.Success(GtinAnswer.NotFound)
                    else -> null
                }
            },
        )

    override suspend fun byIds(ids: List<String>): CatalogResult<FoodsByIdsDto> =
        call(
            build = {
                method = HttpMethod.Get
                url(config.url("/v1/foods"))
                parameter("ids", ids.joinToString(","))
            },
            onSuccess = { VytaJson.decodeFromString(FoodsByIdsDto.serializer(), it.bodyAsText()) },
        )

    override suspend fun search(
        query: String,
        limit: Int,
        cursor: String?,
    ): CatalogResult<FoodSearchDto> =
        call(
            build = {
                method = HttpMethod.Get
                url(config.url("/v1/foods/search"))
                parameter("q", query)
                parameter("limit", limit)
                if (cursor != null) parameter("cursor", cursor)
            },
            onSuccess = { VytaJson.decodeFromString(FoodSearchDto.serializer(), it.bodyAsText()) },
        )

    private suspend fun decodeGtin(response: HttpResponse): GtinAnswer {
        val root = VytaJson.parseToJsonElement(response.bodyAsText()).jsonObject
        return when (val result = root["result"]?.jsonPrimitive?.content) {
            RESULT_FOUND -> {
                val body = root["food"] ?: throw SerializationException("found without a food")
                val food = VytaJson.decodeFromJsonElement(CatalogFoodDto.serializer(), body)
                GtinAnswer.Found(food, response.headers[HttpHeaders.ETag])
            }

            RESULT_NEEDS_REVIEW -> {
                GtinAnswer.NeedsReview(VytaJson.decodeFromJsonElement(NeedsReviewDto.serializer(), root))
            }

            else -> {
                throw SerializationException("unknown result: $result")
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> call(
        build: HttpRequestBuilder.() -> Unit,
        onSuccess: suspend (HttpResponse) -> T,
        onStatus: (HttpStatusCode) -> CatalogResult<T>? = { null },
    ): CatalogResult<T> =
        try {
            val response = client.request(HttpRequestBuilder().apply(build))
            val special = onStatus(response.status)
            when {
                special != null -> special
                response.status.isSuccess() -> CatalogResult.Success(onSuccess(response))
                else -> CatalogResult.Failure(response.toError(nowMillis()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            CatalogResult.Failure(CatalogError.Protocol("undecodable response: ${e::class.simpleName}"))
        } catch (e: IllegalArgumentException) {
            CatalogResult.Failure(CatalogError.Protocol("undecodable response: ${e::class.simpleName}"))
        } catch (
            @Suppress("SwallowedException") e: Exception,
        ) {
            // Only the transport can fail here; the message could carry the URL, so nothing is logged or kept.
            CatalogResult.Failure(CatalogError.Network)
        }
}

private fun HttpResponse.toError(nowMillis: Long): CatalogError {
    // A huge (or hostile) Retry-After must not park requests for days.
    val retryAfter = parseRetryAfter(headers[HttpHeaders.RetryAfter], nowMillis)?.coerceAtMost(MAX_RETRY_AFTER_SECONDS)
    return when (status.value) {
        HttpStatusCode.Unauthorized.value -> CatalogError.Unauthorized
        HttpStatusCode.TooManyRequests.value -> CatalogError.RateLimited(retryAfter)
        HttpStatusCode.UnprocessableEntity.value, HttpStatusCode.BadRequest.value -> CatalogError.Rejected
        else -> CatalogError.Unavailable(retryAfter)
    }
}

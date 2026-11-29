package app.vyta.shared.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException

/** Requests carrying this attribute are sent without a bearer token and never trigger a refresh. */
val SkipAuthKey = AttributeKey<Boolean>("vyta.skipAuth")

/** Raw outcome of a call to the API: either a decoded body or what the server (or the network) said. */
internal sealed interface ProblemCall<out T> {
    data class Success<T>(
        val value: T,
    ) : ProblemCall<T>

    /** A non-2xx answer: HTTP [status], the problem `code` if the body had one, and the `Retry-After` seconds. */
    data class Problem(
        val status: Int,
        val code: String?,
        val retryAfterSeconds: Long?,
    ) : ProblemCall<Nothing>

    /** The answer could not be decoded; only the exception class name is kept, never the body. */
    data class Malformed(
        val reason: String?,
    ) : ProblemCall<Nothing>

    data object Network : ProblemCall<Nothing>
}

/**
 * The one place that talks HTTP for the auth-style endpoints: decodes a 2xx body into [T] (nothing for [Unit]) and
 * turns everything else into a [ProblemCall]; callers map it to their own typed error.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend inline fun <reified T> HttpClient.callProblem(block: HttpRequestBuilder.() -> Unit): ProblemCall<T> =
    try {
        val response = request(HttpRequestBuilder().apply(block))
        if (response.status.isSuccess()) {
            @Suppress("UNCHECKED_CAST")
            ProblemCall.Success(if (T::class == Unit::class) Unit as T else response.body<T>())
        } else {
            response.toProblem()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SerializationException) {
        ProblemCall.Malformed(e::class.simpleName)
    } catch (ignored: Exception) {
        ProblemCall.Network
    }

internal suspend inline fun <reified T> HttpClient.callJson(block: HttpRequestBuilder.() -> Unit): AuthResult<T> =
    when (val call = callProblem<T>(block)) {
        is ProblemCall.Success -> AuthResult.Success(call.value)
        is ProblemCall.Problem -> AuthResult.Failure(mapProblem(call.status, call.code, call.retryAfterSeconds))
        is ProblemCall.Malformed -> AuthResult.Failure(AuthError.Unknown(null, call.reason))
        ProblemCall.Network -> AuthResult.Failure(AuthError.Network)
    }

internal suspend fun HttpResponse.toProblem(): ProblemCall.Problem {
    val problem =
        runCatching { AuthJson.decodeFromString(ProblemDetails.serializer(), bodyAsText()) }.getOrNull()
    val retryAfter = headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
    return ProblemCall.Problem(status.value, problem?.code, retryAfter)
}

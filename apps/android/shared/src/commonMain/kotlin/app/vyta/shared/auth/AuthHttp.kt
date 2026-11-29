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

@Suppress("TooGenericExceptionCaught")
internal suspend inline fun <reified T> HttpClient.callJson(block: HttpRequestBuilder.() -> Unit): AuthResult<T> =
    try {
        val response = request(HttpRequestBuilder().apply(block))
        if (response.status.isSuccess()) {
            @Suppress("UNCHECKED_CAST")
            AuthResult.Success(if (T::class == Unit::class) Unit as T else response.body<T>())
        } else {
            AuthResult.Failure(response.toError())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SerializationException) {
        AuthResult.Failure(AuthError.Unknown(null, e::class.simpleName))
    } catch (ignored: Exception) {
        AuthResult.Failure(AuthError.Network)
    }

internal suspend fun HttpResponse.toError(): AuthError {
    val problem =
        runCatching { AuthJson.decodeFromString(ProblemDetails.serializer(), bodyAsText()) }.getOrNull()
    val retryAfter = headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
    return mapProblem(status.value, problem?.code, retryAfter)
}

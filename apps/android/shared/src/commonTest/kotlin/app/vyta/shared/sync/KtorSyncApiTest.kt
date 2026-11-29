package app.vyta.shared.sync

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.createHttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class KtorSyncApiTest {
    private val logger =
        object : SyncLogger {
            val messages = mutableListOf<String>()

            override fun warn(message: String) {
                messages += message
            }
        }

    private fun api(
        status: HttpStatusCode,
        contentType: String,
        body: String,
        retryAfter: String? = null,
    ): KtorSyncApi {
        val engine =
            MockEngine {
                val headers =
                    buildList {
                        add(HttpHeaders.ContentType to listOf(contentType))
                        retryAfter?.let { add(HttpHeaders.RetryAfter to listOf(it)) }
                    }
                respond(body, status, headersOf(*headers.toTypedArray()))
            }
        return KtorSyncApi(createHttpClient(engine), ApiConfig("https://api.test"), logger) { 1_800_000_000_000L }
    }

    private suspend fun errorOf(api: KtorSyncApi) = (api.push(emptyList()) as SyncResult.Failure).error

    @Test
    fun onlyOurProblemJsonBodyCanProduceABodyRejection() =
        runTest {
            val problem = """{"title":"x","status":422,"code":"validation_error"}"""
            assertEquals(
                SyncError.BodyRejected(422, "validation_error"),
                errorOf(api(HttpStatusCode.UnprocessableEntity, "application/problem+json", problem)),
            )
            // The same JSON under another content type (a proxy, a captive portal) is just a failed request.
            assertEquals(
                SyncError.Server(422),
                errorOf(api(HttpStatusCode.UnprocessableEntity, "application/json", problem)),
            )
            assertEquals(
                SyncError.Server(413),
                errorOf(api(HttpStatusCode.PayloadTooLarge, "text/html", "<html>too big</html>")),
            )
            assertEquals(
                SyncError.BodyRejected(413, "payload_too_large"),
                errorOf(
                    api(HttpStatusCode.PayloadTooLarge, "application/problem+json", """{"code":"payload_too_large"}"""),
                ),
            )
        }

    @Test
    fun otherStatusesAreServerErrorsEvenWithAProblemCode() =
        runTest {
            val problem = """{"code":"validation_error"}"""
            listOf(403, 404, 405, 409, 410, 415).forEach { status ->
                assertEquals(
                    SyncError.Server(status),
                    errorOf(api(HttpStatusCode.fromValue(status), "application/problem+json", problem)),
                )
            }
        }

    @Test
    fun retryAfterIsReadFromSecondsAndHttpDates() =
        runTest {
            assertEquals(
                SyncError.Server(503, 45),
                errorOf(api(HttpStatusCode.ServiceUnavailable, "application/problem+json", "{}", retryAfter = "45")),
            )
            assertEquals(
                SyncError.RateLimited(120),
                errorOf(
                    api(
                        HttpStatusCode.TooManyRequests,
                        "application/problem+json",
                        """{"code":"sync_busy"}""",
                        retryAfter = "Fri, 15 Jan 2027 08:02:00 GMT",
                    ),
                ),
            )
        }

    @Test
    fun anOversizedProblemBodyIsReadOnlyUpToTheCap() =
        runTest {
            val huge = """{"code":"validation_error","detail":"${"x".repeat(100_000)}"}"""
            // Cut at 8 KiB the JSON no longer parses, so no code is trusted: a plain server failure.
            assertEquals(
                SyncError.Server(422),
                errorOf(api(HttpStatusCode.UnprocessableEntity, "application/problem+json", huge)),
            )
        }

    @Test
    fun theAppClientHasTimeouts() {
        val client = createHttpClient(MockEngine { respond("", HttpStatusCode.OK) })
        assertNotNull(client.plugin(HttpTimeout))
    }
}

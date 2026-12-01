package app.vyta.shared.catalog

import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.createHttpClient
import app.vyta.shared.food.CatalogSharing
import app.vyta.shared.food.Food
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.StoredShare
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Walks up from the test working directory to a file of the repository's shared `contracts` folder. */
internal fun contractFile(relativePath: String): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        val candidate = File(dir, "contracts/$relativePath")
        if (candidate.isFile) return candidate
        dir = dir.parentFile
    }
    error("contracts/$relativePath not found above ${System.getProperty("user.dir")}")
}

private const val NOW = 1_800_000_000_000L
private const val GTIN = "04601000000012"
private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, "application/json")

/** The server owns the JSON files in contracts/catalog; these tests decode the very same files. */
class CatalogContractTest {
    private fun api(
        status: HttpStatusCode = HttpStatusCode.OK,
        body: String = "",
        headers: io.ktor.http.Headers = JSON_HEADERS,
        onRequest: (io.ktor.client.request.HttpRequestData) -> Unit = {},
    ): KtorCatalogApi {
        val engine =
            MockEngine { request ->
                onRequest(request)
                respond(body, status, headers)
            }
        return KtorCatalogApi(createHttpClient(engine), ApiConfig("https://api.test")) { NOW }
    }

    private fun fixture(name: String) = contractFile("catalog/$name").readText()

    private fun failure(result: CatalogResult<*>): CatalogError = (result as CatalogResult.Failure).error

    private fun <T> success(result: CatalogResult<T>): T = (result as CatalogResult.Success).value

    @Test
    fun foundFixtureDecodesWithUnitsAttributionAndEtag() =
        runTest {
            val headers =
                headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.ETag to listOf("W/\"abc\""),
                )
            val answer = success(api(body = fixture("by-gtin-found.json"), headers = headers).byGtin(GTIN))
            val found = assertIs<GtinAnswer.Found>(answer)
            assertEquals("W/\"abc\"", found.etag)
            val food = found.food
            assertEquals("Йогурт", food.name)
            assertEquals("off", food.source)
            assertEquals("approved", food.status)
            assertEquals(false, food.owned)
            assertEquals(Nutrients(120.0, 5.0, 7.0, 9.6, fiber = null, sugar = 9.0, salt = 0.1), food.per100)
            assertEquals(listOf("порция" to 125.0, "упаковка" to 500.0), food.units.map { it.name to it.grams })
            assertEquals("ODbL-1.0", food.attribution?.license)
        }

    @Test
    fun needsReviewFixtureDecodesAsADraftNotAFood() =
        runTest {
            val answer = success(api(body = fixture("by-gtin-needs-review.json")).byGtin(GTIN))
            val draft = assertIs<GtinAnswer.NeedsReview>(answer).draft
            assertEquals("Сомнительный напиток", draft.prefill.name)
            assertEquals(10.0, draft.prefill.per100.kcal)
            assertNull(draft.prefill.per100.fiber)
            assertEquals(listOf("energy_mismatch"), draft.flags)
        }

    @Test
    fun idsAndSearchFixturesDecode() =
        runTest {
            val ids = success(api(body = fixture("foods-by-ids.json")).byIds(listOf("a", "b")))
            assertTrue(ids.foods.isNotEmpty())
            val reference = ids.foods.single { it.source == "reference" && it.medianCount == null }
            assertEquals("Гречка отварная", reference.name)
            assertEquals(FoodSource.REFERENCE, FoodSource.fromDb(reference.source))
            assertEquals(null, reference.attribution)
            assertEquals(null, reference.medianCount)
            val median = ids.foods.single { it.medianCount != null }
            assertEquals(77, median.medianCount)
            assertEquals("ODbL-1.0", median.attribution?.license) // derived from Open Food Facts
            assertTrue(ids.missing.isNotEmpty())
            val page = success(api(body = fixture("search.json")).search("овсян", 20))
            assertEquals("Овсяная каша", page.foods.single().name)
            assertNotNull(page.nextCursor)
        }

    @Test
    fun theRequestsCarryTheDocumentedParameters() =
        runTest {
            var seen: io.ktor.client.request.HttpRequestData? = null
            val client = api(body = fixture("by-gtin-found.json")) { seen = it }
            client.byGtin(GTIN, etag = "W/\"abc\"")
            assertEquals("/v1/foods/by-gtin/$GTIN", seen?.url?.encodedPath)
            assertEquals("W/\"abc\"", seen?.headers?.get(HttpHeaders.IfNoneMatch))
            api(body = fixture("search.json")) { seen = it }.search("каша", 20, "c1")
            assertEquals("каша", seen?.url?.parameters?.get("q"))
            assertEquals("c1", seen?.url?.parameters?.get("cursor"))
            assertEquals("20", seen?.url?.parameters?.get("limit"))
            api(body = fixture("foods-by-ids.json")) { seen = it }.byIds(listOf("a", "b"))
            assertEquals("a,b", seen?.url?.parameters?.get("ids"))
        }

    @Test
    fun aHugeRetryAfterIsClampedToSixHours() =
        runTest {
            val headers = headersOf(HttpHeaders.RetryAfter, "99999999")
            assertEquals(
                CatalogError.RateLimited(MAX_RETRY_AFTER_SECONDS),
                failure(api(HttpStatusCode.TooManyRequests, headers = headers).byGtin(GTIN)),
            )
            assertEquals(6L * 60 * 60, MAX_RETRY_AFTER_SECONDS)
        }

    @Test
    fun aFoundAnswerWithoutAFoodIsAProtocolErrorNotANetworkOne() =
        runTest {
            assertIs<CatalogError.Protocol>(failure(api(body = """{"result":"found"}""").byGtin(GTIN)))
        }

    @Test
    fun theCodeIsEncodedInThePath() =
        runTest {
            var path: String? = null
            api(body = fixture("by-gtin-found.json")) { path = it.url.encodedPath }.byGtin("04601 000/..")
            assertEquals("/v1/foods/by-gtin/04601%20000%2F..", path)
        }

    @Test
    fun statusesMapToTheDocumentedOutcomes() =
        runTest {
            assertEquals(GtinAnswer.NotModified, success(api(HttpStatusCode.NotModified).byGtin(GTIN, "x")))
            assertEquals(GtinAnswer.NotFound, success(api(HttpStatusCode.NotFound).byGtin(GTIN)))
            assertEquals(CatalogError.Unauthorized, failure(api(HttpStatusCode.Unauthorized).byGtin(GTIN)))
            assertEquals(CatalogError.Rejected, failure(api(HttpStatusCode.UnprocessableEntity).byGtin(GTIN)))
            val limited = headersOf(HttpHeaders.RetryAfter, "7")
            assertEquals(
                CatalogError.RateLimited(7),
                failure(api(HttpStatusCode.TooManyRequests, headers = limited).byGtin(GTIN)),
            )
            assertEquals(
                CatalogError.Unavailable(30),
                failure(
                    api(
                        HttpStatusCode.ServiceUnavailable,
                        headers = headersOf(HttpHeaders.RetryAfter, "30"),
                    ).byGtin(GTIN),
                ),
            )
            assertIs<CatalogError.Protocol>(failure(api(body = "{not json").byGtin(GTIN)))
        }

    @Test
    fun aTransportFailureIsANetworkError() =
        runTest {
            val engine = MockEngine { throw IOException("offline") }
            val api = KtorCatalogApi(createHttpClient(engine), ApiConfig("https://api.test")) { NOW }
            assertEquals(CatalogError.Network, failure(api.byIds(listOf("a"))))
        }

    @Test
    fun shareTransitionsTableAgreesWithTheClientRule() {
        val cases =
            Json
                .parseToJsonElement(contractFile("catalog/share-transitions.json").readText())
                .jsonObject
                .getValue("cases")
                .jsonArray
        assertTrue(cases.size >= 20)
        for (case in cases) {
            val c = case.jsonObject
            val name = c.getValue("name").jsonPrimitive.content
            val stored =
                c["stored"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonObject?.let {
                    StoredShare(
                        FoodStatus.fromDb(it.getValue("status").jsonPrimitive.content),
                        it.getValue("share_requested").jsonPrimitive.boolean,
                    )
                }
            val actual =
                CatalogSharing.deriveStatus(
                    stored,
                    c.getValue("content_changed").jsonPrimitive.boolean,
                    c.getValue("share_requested").jsonPrimitive.boolean,
                )
            assertEquals(c.getValue("expected_status").jsonPrimitive.content, actual.dbValue, name)
        }
    }

    @Test
    fun contentChangeCoversExactlyTheFieldsAModeratorReviews() {
        val base =
            Food(
                "f",
                "4601",
                "Каша",
                "Бренд",
                Nutrients(100.0, 5.0, 3.0, 15.0),
                FoodSource.USER,
                FoodStatus.APPROVED,
                1,
                1,
            )
        assertEquals(false, CatalogSharing.contentChanged(base, base.copy(updatedAt = 9, shareRequested = true)))
        assertEquals(true, CatalogSharing.contentChanged(base, base.copy(name = "Другая")))
        assertEquals(true, CatalogSharing.contentChanged(base, base.copy(brand = null)))
        assertEquals(true, CatalogSharing.contentChanged(base, base.copy(gtin = null)))
        assertEquals(true, CatalogSharing.contentChanged(base, base.copy(per100 = base.per100.copy(fiber = 1.0))))
    }
}

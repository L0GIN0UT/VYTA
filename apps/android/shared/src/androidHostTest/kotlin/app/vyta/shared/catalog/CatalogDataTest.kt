@file:Suppress("MagicNumber", "TooManyFunctions")

package app.vyta.shared.catalog

import app.vyta.shared.db.Recipe_items
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.CatalogSharing
import app.vyta.shared.food.FoodOrigin
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SetCatalogSharing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CODE = "04601000000012"
private val OATS = Nutrients(100.0, 5.0, 3.0, 15.0)

private fun dto(
    id: String = "cat-1",
    gtin: String? = "4601000000012",
    status: String = "approved",
    source: String = "off",
    units: List<CatalogUnitDto> = listOf(CatalogUnitDto("cu-1", "порция", 125.0)),
) = CatalogFoodDto(id, gtin, "Йогурт", "Бренд", OATS, source, status, false, 10, 20, units)

class CatalogDataTest : DbTest() {
    private val catalog = SqlDelightCatalogRepository(env.database, env.clock, Dispatchers.Unconfined)
    private val pending = SqlDelightPendingLookupStore(env.database, env.clock, Dispatchers.Unconfined)
    private val api = FakeCatalogApi()

    private fun lookup(scope: TestScope) = LookupBarcode(catalog, api, pending, env.clock, scope, env.guard)

    private fun found(food: CatalogFoodDto = dto(), etag: String? = "W/\"1\"") =
        CatalogResult.Success(GtinAnswer.Found(food, etag))

    // ---- cache ----

    @Test
    fun cachingStoresAReadOnlyCopyWithUnitsAndNeverQueuesAnOutboxOp() =
        runTest {
            val stored = catalog.store(dto(), "W/\"1\"")
            assertEquals(FoodOrigin.CATALOG, stored.origin)
            assertEquals("W/\"1\"", stored.catalogEtag)
            assertEquals(env.clock.nowMillis(), stored.cachedAt)
            assertEquals(listOf("порция" to 125.0), env.foods.units("cat-1").map { it.name to it.grams })
            assertTrue(env.outbox().isEmpty())
            assertEquals("cat-1", catalog.cachedByGtin14(CODE)?.id)
            assertNull(catalog.ownByGtin14(CODE))
        }

    @Test
    fun cachingAgainReplacesTheUnitsAndKeepsOneRow() =
        runTest {
            catalog.store(dto(), "W/\"1\"")
            catalog.store(dto(units = listOf(CatalogUnitDto("cu-2", "упаковка", 500.0))), "W/\"2\"")
            assertEquals(listOf("упаковка"), env.foods.units("cat-1").map { it.name })
            assertEquals("W/\"2\"", catalog.cachedByGtin14(CODE)?.catalogEtag)
            assertEquals(
                1L,
                env.database.foodQueries
                    .countCatalogFoods()
                    .executeAsOne(),
            )
        }

    @Test
    fun aCachedFoodNeverReplacesTheUsersOwnFoodWithTheSameId() =
        runTest {
            val mine = food("Моя")
            val kept = catalog.store(dto(id = mine.id, gtin = null), null)
            assertEquals(FoodOrigin.LOCAL, kept.origin)
            assertEquals("Моя", env.foods.get(mine.id)?.name)
            assertNull(
                env.database.foodQueries
                    .selectFoodAnyById(mine.id)
                    .executeAsOne()
                    .cached_at,
            )
        }

    @Test
    fun cachedFoodsOfOtherAuthorsAreNeverAdoptedOnLogin() =
        runTest {
            catalog.store(dto(source = "user"), null)
            env.guard.onLogin("user-1")
            assertNull(
                env.database.foodQueries
                    .selectFoodAnyById("cat-1")
                    .executeAsOne()
                    .created_by,
            )
        }

    @Test
    fun editingACachedFoodMakesAPrivateUserCopyAndLeavesTheCacheAlone() =
        runTest {
            catalog.store(dto(), null)
            env.guard.onLogin("user-1")
            val saved = env.saveFood(ManualFoodInput(id = "cat-1", name = "Мой йогурт", per100 = OATS)).successOrFail()
            assertNotEquals("cat-1", saved.food.id)
            assertEquals("cat-1", saved.copiedFromId)
            assertEquals(FoodStatus.PRIVATE, saved.food.status)
            assertEquals("Йогурт", env.foods.get("cat-1")?.name)
            assertEquals(FoodOrigin.CATALOG, env.foods.get("cat-1")?.origin)
            assertEquals(1, env.outbox().count { it.entity == "food" }) // only the copy is queued
        }

    @Test
    fun signOutWipesTheCacheAndThePendingLookups() =
        runTest {
            catalog.store(dto(), null)
            pending.defer(CODE, null)
            env.guard.onLogin("user-1")
            env.guard.onLogout()
            assertEquals(
                0L,
                env.database.foodQueries
                    .countCatalogFoods()
                    .executeAsOne(),
            )
            assertEquals(0L, pending.count())
        }

    @Test
    fun ownFoodsAreFoundByAnyFormOfTheirCode() =
        runTest {
            env.saveFood(ManualFoodInput(name = "Свой", per100 = OATS, gtin = "4601000000012")).successOrFail()
            assertEquals("Свой", catalog.ownByGtin14(CODE)?.name)
        }

    @Test
    fun pruneDropsOnlyOldUnreferencedCacheRows() =
        runTest {
            catalog.store(dto(id = "old"), null)
            catalog.store(dto(id = "used", gtin = null), null)
            catalog.store(dto(id = "orphan-unit", gtin = null), null)
            env.database.recipeQueries.upsertRecipeItem(Recipe_items("ri", "r", "used", 10.0, 1, null))
            env.clock.millis += 100
            catalog.store(dto(id = "fresh", gtin = null), null)
            val left = catalog.prune(env.clock.nowMillis() - 50)
            assertEquals(2L, left) // "used" (referenced) and "fresh" (recent)
            assertNull(env.foods.get("old"))
            assertEquals(emptyList(), env.foods.units("old"))
            assertEquals("used", env.foods.get("used")?.id)
        }

    // ---- hydrate ----

    @Test
    fun hydrationFetchesReferencedMissingFoodsInChunksAndTreatsMissingAsNothing() =
        runTest {
            for (i in 1..205) {
                env.database.recipeQueries.upsertRecipeItem(
                    Recipe_items("ri-$i", "r", "f-%03d".format(i), 1.0, 1, null),
                )
            }
            api.idsAnswer = { ids ->
                CatalogResult.Success(
                    FoodsByIdsDto(
                        foods = ids.filter { it != "f-007" }.map { dto(id = it, gtin = null, units = emptyList()) },
                        missing = ids.filter { it == "f-007" },
                    ),
                )
            }
            val cached = HydrateCatalogFoods(catalog, api, env.clock, env.guard)()
            assertEquals(listOf(100, 100, 5), api.idsCalls.map { it.size })
            assertEquals(204, cached)
            assertNull(env.foods.get("f-007")) // missing stays missing; nothing is deleted or invented
            assertEquals(emptyList(), catalog.missingReferencedFoodIds(10)) // asked again only after the backoff
            env.clock.millis += HydrateCatalogFoods.MISSING_BACKOFF_MILLIS + 1
            assertEquals(listOf("f-007"), catalog.missingReferencedFoodIds(10))
        }

    @Test
    fun hydrationStopsOnAFailedRequestAndKeepsWhatItHas() =
        runTest {
            env.database.recipeQueries.upsertRecipeItem(Recipe_items("ri", "r", "x", 1.0, 1, null))
            api.idsAnswer = { CatalogResult.Failure(CatalogError.Network) }
            assertEquals(0, HydrateCatalogFoods(catalog, api, env.clock, env.guard)())
        }

    // ---- pending lookups ----

    @Test
    fun deferringIsIdempotentCappedAndExpires() =
        runTest {
            pending.defer(CODE, null)
            pending.defer(CODE, null)
            assertEquals(1L, pending.count())
            repeat(PendingLookupPolicy.MAX_ROWS + 5) { i ->
                env.clock.millis += 1
                pending.defer("%014d".format(i), null)
            }
            assertEquals(PendingLookupPolicy.MAX_ROWS.toLong(), pending.count())
            env.clock.millis += PendingLookupPolicy.TTL_MILLIS + 1
            pending.expire()
            assertEquals(0L, pending.count())
        }

    @Test
    fun backoffGrowsFromAMinuteToSixHoursAndTheRowIsDroppedAfterTenFailures() =
        runTest {
            assertEquals(60_000L, PendingLookupPolicy.delayAfter(1))
            assertEquals(120_000L, PendingLookupPolicy.delayAfter(2))
            assertEquals(PendingLookupPolicy.MAX_DELAY_MILLIS, PendingLookupPolicy.delayAfter(30))
            pending.defer(CODE, null)
            repeat(PendingLookupPolicy.MAX_ATTEMPTS - 1) {
                pending.failed(CODE)
                assertEquals(1L, pending.count())
            }
            pending.failed(CODE)
            assertEquals(0L, pending.count())
        }

    // ---- lookup chain ----

    @Test
    fun anOwnFoodWinsAndNoRequestIsMade() =
        runTest {
            env.saveFood(ManualFoodInput(name = "Свой", per100 = OATS, gtin = "4601000000012")).successOrFail()
            val result = assertIs<BarcodeLookup.Found>(lookup(this)(CODE))
            assertEquals(FoundVia.OWN, result.via)
            assertTrue(api.gtinCalls.isEmpty())
        }

    @Test
    fun aCachedFoodAnswersOfflineAndIsRevalidatedInTheBackgroundWithItsEtag() =
        runTest {
            catalog.store(dto(), "W/\"1\"")
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotModified)
            env.clock.millis += 61_000
            val result = assertIs<BarcodeLookup.Found>(lookup(this)(CODE))
            assertEquals(FoundVia.CACHE, result.via)
            advanceUntilIdle()
            assertEquals(listOf<Pair<String, String?>>(CODE to "W/\"1\""), api.gtinCalls)
            assertEquals(env.clock.nowMillis(), catalog.cachedByGtin14(CODE)?.cachedAt) // touched by the 304
        }

    @Test
    fun aFailedRevalidationKeepsTheCachedFood() =
        runTest {
            catalog.store(dto(), "W/\"1\"")
            lookup(this)(CODE)
            advanceUntilIdle()
            assertEquals("cat-1", catalog.cachedByGtin14(CODE)?.id)
            assertEquals(0L, pending.count()) // a background check never defers anything
        }

    @Test
    fun aRemoteHitIsCachedAndRepeatedScansReuseTheAnswerForAMinute() =
        runTest {
            api.gtinAnswers += found()
            val lookup = lookup(this)
            val first = assertIs<BarcodeLookup.Found>(lookup(CODE))
            assertEquals(FoundVia.CATALOG, first.via)
            assertEquals("cat-1", catalog.cachedByGtin14(CODE)?.id)
            // From the cache now, which triggers one background revalidation (not a second lookup chain).
            assertEquals(FoundVia.CACHE, assertIs<BarcodeLookup.Found>(lookup(CODE)).via)
        }

    @Test
    fun anUnknownCodeIsNotFoundAndIsMemoisedForAMinute() =
        runTest {
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            val lookup = lookup(this)
            assertEquals(BarcodeLookup.NotFound, lookup(CODE))
            assertEquals(BarcodeLookup.NotFound, lookup(CODE))
            assertEquals(1, api.gtinCalls.size)
            env.clock.millis += 61_000
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            lookup(CODE)
            assertEquals(2, api.gtinCalls.size)
        }

    @Test
    fun aNeedsReviewDraftIsNeverCachedOrStoredAsAFood() =
        runTest {
            val draft =
                NeedsReviewDto(
                    CODE,
                    PrefillDto("Сомнительный", null, PrefillPer100Dto(kcal = 10.0)),
                    listOf("energy_mismatch"),
                )
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NeedsReview(draft))
            assertEquals(BarcodeLookup.NeedsReview(draft), lookup(this)(CODE))
            assertEquals(
                0L,
                env.database.foodQueries
                    .countCatalogFoods()
                    .executeAsOne(),
            )
            assertEquals(0L, pending.count())
        }

    @Test
    fun noNetworkOrAnUnavailableCatalogDefersTheCodeButRateLimitingDoesNot() =
        runTest {
            val lookup = lookup(this)
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)
            assertEquals(BarcodeLookup.Deferred(DeferReason.OFFLINE), lookup(CODE))
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unavailable(30))
            assertEquals(BarcodeLookup.Deferred(DeferReason.RETRY_SOON), lookup("04006381333931"))
            assertEquals(2L, pending.count())
            api.gtinAnswers += CatalogResult.Failure(CatalogError.RateLimited(9))
            assertEquals(BarcodeLookup.RateLimited(9), lookup("04600000000015"))
            assertEquals(2L, pending.count())
        }

    @Test
    fun deferredCodesAreResolvedSilentlyWhenTheNetworkReturns() =
        runTest {
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)
            val lookup = lookup(this)
            lookup(CODE)
            env.clock.millis += 61_000
            api.gtinAnswers += found()
            assertEquals(1, ResolvePendingLookups(pending, lookup, catalog)().settled)
            assertEquals(0L, pending.count())
            assertEquals("cat-1", catalog.cachedByGtin14(CODE)?.id)
        }

    @Test
    fun anAnsweringButUnavailableCatalogIsRetriedSoonNotCalledOffline() =
        runTest {
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unavailable(null))

            assertEquals(BarcodeLookup.Deferred(DeferReason.RETRY_SOON), lookup(this)(CODE))
        }

    @Test
    fun aDeferredCodeThatStaysUnreachableBacksOffAndARateLimitStopsTheRun() =
        runTest {
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)
            val lookup = lookup(this)
            lookup(CODE)
            lookup("04006381333931")
            env.clock.millis += 61_000
            api.gtinAnswers += CatalogResult.Failure(CatalogError.RateLimited(120))
            assertEquals(0, ResolvePendingLookups(pending, lookup, catalog)().settled)
            assertEquals(1, api.gtinCalls.size - 2) // the run stopped after the first 429
            assertEquals(listOf(CODE), pending.due(10).map { it.gtin14 }) // the first one tried backs off
        }

    // ---- sharing ----

    @Test
    fun sharingAndWithdrawingWorkOfflineAndQueueTheFlagWithTheDerivedStatus() =
        runTest {
            env.guard.onLogin("user-1")
            val mine = food("Борщ")
            val set = SetCatalogSharing(env.foods, env.guard)

            val shared = set(mine.id, true).successOrFail()
            assertEquals(FoodStatus.PENDING, shared.status)
            assertEquals(true, shared.shareRequested)
            val withdrawn = set(mine.id, false).successOrFail()
            assertEquals(FoodStatus.PRIVATE, withdrawn.status)
            assertEquals(false, withdrawn.shareRequested)
            val payloads = env.outbox().filter { it.entity == "food" }.map { it.payload }
            assertTrue(payloads.last().contains("\"share_requested\":false"))
            assertTrue(payloads.any { it.contains("\"share_requested\":true") })
        }

    @Test
    fun hiddenStaysHiddenAndCatalogFoodsCannotBeShared() =
        runTest {
            env.guard.onLogin("user-1")
            val mine = food("Борщ")
            env.foods.save(mine.copy(status = FoodStatus.HIDDEN, shareRequested = true), emptyList())
            val set = SetCatalogSharing(env.foods, env.guard)
            assertEquals(FoodStatus.HIDDEN, set(mine.id, false).successOrFail().status)
            catalog.store(dto(source = "user"), null, owner = "user-1")
            assertIs<app.vyta.shared.common.DomainResult.Failure>(set("cat-1", true))
            assertEquals(FoodSource.USER, env.foods.get(mine.id)?.source)
        }

    @Test
    fun editingSharedContentGoesBackToReviewButEditingAPrivateFoodDoesNot() =
        runTest {
            env.guard.onLogin("user-1")
            val shared =
                env.saveFood(ManualFoodInput(name = "Общий", per100 = OATS, shareRequested = true)).successOrFail().food
            assertEquals(FoodStatus.PENDING, shared.status)
            env.foods.save(shared.copy(status = FoodStatus.APPROVED), emptyList())
            val edited = env.saveFood(ManualFoodInput(id = shared.id, name = "Общий 2", per100 = OATS)).successOrFail()
            assertEquals(FoodStatus.PENDING, edited.food.status) // flag kept (null input), content changed
            val own = food("Личный")
            val same = env.saveFood(ManualFoodInput(id = own.id, name = "Личный 2", per100 = OATS)).successOrFail()
            assertEquals(FoodStatus.PRIVATE, same.food.status)
            assertEquals(CatalogSharing.deriveStatus(null, false, false), FoodStatus.PRIVATE)
        }

    @Test
    fun offeringARejectedFoodAgainGoesThroughWithdrawnSoTheServerSeesTheFlagChange() =
        runTest {
            env.guard.onLogin("user-1")
            val mine = food("Борщ")
            env.foods.save(mine.copy(status = FoodStatus.REJECTED, shareRequested = true), emptyList())
            val before = env.outbox().size

            val result = SetCatalogSharing(env.foods, env.guard)(mine.id, true).successOrFail()

            assertEquals(FoodStatus.PENDING, result.status)
            val sent = env.outbox().drop(before).map { it.payload }
            assertEquals(2, sent.size)
            assertTrue(sent[0].contains("\"share_requested\":false"))
            assertTrue(sent[1].contains("\"share_requested\":true"))
        }

    @Test
    fun theUnsentFlagFollowsTheOutbox() =
        runTest {
            val mine = food("Борщ")
            assertEquals(true, env.foods.observeHasUnsentChanges(mine.id).first()) // the save is still queued
            env.database.outboxQueries.selectAll(10).executeAsList().forEach {
                env.database.outboxQueries.deleteByOpId(it.op_id)
            }
            assertEquals(false, env.foods.observeHasUnsentChanges(mine.id).first())
        }
}

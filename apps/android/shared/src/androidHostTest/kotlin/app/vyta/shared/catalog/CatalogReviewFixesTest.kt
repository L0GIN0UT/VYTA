@file:Suppress("MagicNumber", "TooManyFunctions")

package app.vyta.shared.catalog

import app.vyta.shared.db.Food_units
import app.vyta.shared.db.Recipe_items
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CODE = "04601000000012"
private const val OTHER_CODE = "04006381333931"
private val PER100 = Nutrients(100.0, 5.0, 3.0, 15.0)

private fun dto(
    id: String = "cat-1",
    gtin: String? = "4601000000012",
    owned: Boolean = false,
    units: List<CatalogUnitDto> = emptyList(),
) = CatalogFoodDto(id, gtin, "Йогурт", "Бренд", PER100, "off", "approved", owned, 10, 20, units)

/** Fixes of the first review round: data safety of the cache, the deferred-lookup queue and the share flag. */
class CatalogReviewFixesTest : DbTest() {
    private val catalog = SqlDelightCatalogRepository(env.database, env.clock, Dispatchers.Unconfined)
    private val pending = SqlDelightPendingLookupStore(env.database, env.clock, Dispatchers.Unconfined)
    private val api = FakeCatalogApi()

    private fun lookup(scope: TestScope) = LookupBarcode(catalog, api, pending, env.clock, scope, env.guard)

    // ---- D1: prune never touches units of foods that have not arrived yet ----

    @Test
    fun pruningLeavesUnitsOfFoodsThatSyncHasNotDeliveredYet() =
        runTest {
            env.database.foodQueries.upsertUnit(Food_units("u-early", "food-not-here-yet", "шт", 10.0, 1, null))
            catalog.store(dto(units = listOf(CatalogUnitDto("cu", "порция", 125.0))), null)
            env.clock.millis += 1_000

            catalog.prune(env.clock.nowMillis())

            assertNull(env.foods.get("cat-1"))
            assertEquals(
                emptyList(),
                env.database.foodQueries
                    .selectAllUnitsByFood("cat-1")
                    .executeAsList(),
            )
            assertEquals(
                1,
                env.database.foodQueries
                    .selectAllUnitsByFood("food-not-here-yet")
                    .executeAsList()
                    .size,
            )
        }

    // ---- D3: own foods and stale sessions are never cached ----

    @Test
    fun anOwnFoodOfTheCatalogAnswerIsNotCached() =
        runTest {
            assertNull(catalog.cache(dto(owned = true), null, null))
            assertEquals(
                0L,
                env.database.foodQueries
                    .countCatalogFoods()
                    .executeAsOne(),
            )
        }

    @Test
    fun anAnswerOfAnotherSessionIsDropped() =
        runTest {
            env.guard.onLogin("user-2")
            assertNull(catalog.cache(dto(), null, ownerAtStart = "user-1"))
            assertNotNull(catalog.cache(dto(), null, ownerAtStart = "user-2"))
        }

    @Test
    fun anOwnFoodFoundByCodeIsDeferredUntilSyncBringsItInstead() =
        runTest {
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(dto(owned = true), "W/\"1\""))
            assertEquals(BarcodeLookup.Deferred(DeferReason.OWN_FOOD), lookup(this)(CODE))
            assertEquals(
                0L,
                env.database.foodQueries
                    .countCatalogFoods()
                    .executeAsOne(),
            )
            // The food arrives by sync: the queue then settles the code without asking the catalog.
            env.saveFood(ManualFoodInput(name = "Свой", per100 = PER100, gtin = "4601000000012")).successOrFail()
            assertEquals(1, ResolvePendingLookups(pending, lookup(this), catalog)().settled)
            assertEquals(1, api.gtinCalls.size)
        }

    // ---- D4: a food the catalog took back stops being found ----

    @Test
    fun aRevalidationThatFindsNothingDropsAnUnusedCopy() =
        runTest {
            catalog.store(dto(), "W/\"1\"")
            env.clock.millis += 61_000
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            lookup(this)(CODE)
            advanceUntilIdle()
            assertNull(env.foods.get("cat-1"))
        }

    @Test
    fun aCopyThatEntriesStillUseIsKeptButHiddenFromLookupAndSearch() =
        runTest {
            catalog.store(dto(), "W/\"1\"")
            env.database.recipeQueries.upsertRecipeItem(Recipe_items("ri", "r", "cat-1", 10.0, 1, null))
            catalog.retire("cat-1")

            assertNotNull(env.foods.get("cat-1")) // the recipe can still be read
            assertNull(catalog.cachedByGtin14(CODE))
            assertEquals(emptyList(), env.foods.observeSearch("йогурт").first())
        }

    // ---- D2: the request flag goes out only with a save that changed it ----

    private fun foodPayloads() = env.outbox().filter { it.entity == "food" }.map { it.payload }

    @Test
    fun theShareFlagIsSentOnlyByTheSaveThatChangedIt() =
        runTest {
            env.guard.onLogin("user-1")
            val saved = env.saveFood(ManualFoodInput(name = "Борщ", per100 = PER100)).successOrFail().food
            assertEquals(false, foodPayloads().last().contains("share_requested")) // new and private: nothing to say

            env.saveFood(ManualFoodInput(id = saved.id, name = "Борщ 2", per100 = PER100))
            assertEquals(false, foodPayloads().last().contains("share_requested")) // content only

            SetCatalogSharing(env.foods, env.guard)(saved.id, true).successOrFail()
            assertTrue(foodPayloads().last().contains("\"share_requested\":true"))

            env.saveFood(ManualFoodInput(id = saved.id, name = "Борщ 3", per100 = PER100))
            assertEquals(false, foodPayloads().last().contains("share_requested")) // an edit made from this state

            SetCatalogSharing(env.foods, env.guard)(saved.id, false).successOrFail()
            assertTrue(foodPayloads().last().contains("\"share_requested\":false"))
        }

    @Test
    fun aNewFoodOfferedFromTheStartCarriesTheFlag() =
        runTest {
            env.saveFood(ManualFoodInput(name = "Борщ", per100 = PER100, shareRequested = true)).successOrFail()
            assertTrue(foodPayloads().last().contains("\"share_requested\":true"))
        }

    // ---- D7: refused or parked requests still count as unsent ----

    @Test
    fun aRefusedChangeStillCountsAsUnsent() =
        runTest {
            val mine = food("Борщ")
            env.driver.execute(null, "UPDATE outbox SET status = 'dead'", 0)
            assertEquals(true, env.foods.observeHasUnsentChanges(mine.id).first())
            env.driver.execute(null, "DELETE FROM outbox", 0)
            assertEquals(false, env.foods.observeHasUnsentChanges(mine.id).first())
        }

    // ---- S1: only 14 digits ever reach the URL and the queue ----

    @Test
    fun aCodeThatIsNotFourteenDigitsIsRefusedBeforeAnyRequest() =
        runTest {
            val lookup = lookup(this)
            for (bad in listOf("", "123", "4601000000012", "0460100000001x", "04601000000012/..", "0460100000001٣")) {
                assertEquals(BarcodeLookup.Failed, lookup(bad), bad)
            }
            assertTrue(api.gtinCalls.isEmpty())
            assertEquals(0L, pending.count())
        }

    @Test
    fun theQueueRefusesRowsWithNonDigitCodes() {
        assertFailsWith<Exception> {
            env.driver.execute(
                null,
                "INSERT INTO pending_lookups (gtin14, created_at, next_attempt_at) VALUES ('abcdefghijklmn', 1, 1)",
                0,
            )
        }
    }

    // ---- C3 / C4: the queue run and what sign-out forgets ----

    @Test
    fun aRefusedSessionKeepsTheCodesAndStopsTheRun() =
        runTest {
            pending.defer(CODE, null)
            pending.defer(OTHER_CODE, null)
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unauthorized)

            assertEquals(0, ResolvePendingLookups(pending, lookup(this), catalog)().settled)

            assertEquals(2L, pending.count())
            assertEquals(1, api.gtinCalls.size)
            // The first one tried is postponed; the other one waits.
            assertEquals(listOf(CODE), pending.due(10).map { it.gtin14 })
            assertEquals(
                listOf(0, 0),
                env.database.pendingLookupQueries.selectAllPendingLookups().executeAsList().map {
                    it.attempts.toInt()
                },
            )
        }

    @Test
    fun noNetworkStopsTheRunAfterTheFirstFailure() =
        runTest {
            pending.defer(CODE, null)
            pending.defer(OTHER_CODE, null)
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)

            ResolvePendingLookups(pending, lookup(this), catalog)().settled

            assertEquals(1, api.gtinCalls.size)
        }

    @Test
    fun signingOutForgetsTheRememberedAnswers() =
        runTest {
            val lookup = lookup(this)
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            lookup(CODE)
            lookup.clear()
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            lookup(CODE)
            assertEquals(2, api.gtinCalls.size)
        }

    // ---- L4: the previous account's code is never written into the next account's queue ----

    @Test
    fun aCodeScannedBeforeAnAccountSwitchIsNotQueuedForTheNewAccount() =
        runTest {
            env.guard.onLogin("user-1")
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)
            api.beforeAnswer = { env.guard.onLogin("user-2") } // the account changes while the request is in flight

            assertEquals(BarcodeLookup.Failed, lookup(this)(CODE))

            assertEquals(0L, pending.count())
        }

    // ---- L5: an own food scanned before sync asks for a pull and counts no attempt ----

    @Test
    fun anOwnFoodNotSyncedYetAsksForAPullAndFollowsTheNormalBackoff() =
        runTest {
            var pulls = 0
            val lookup = LookupBarcode(catalog, api, pending, env.clock, this, env.guard, requestPull = { pulls++ })
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(dto(owned = true), "W/\"1\""))
            assertEquals(BarcodeLookup.Deferred(DeferReason.OWN_FOOD), lookup(CODE))
            assertEquals(1, pulls)

            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(dto(owned = true), "W/\"1\""))
            ResolvePendingLookups(pending, lookup, catalog)()

            assertEquals(2, pulls)
            // The normal backoff applies: one attempt counted and the next try a minute later (ten at most).
            val row =
                env.database.pendingLookupQueries
                    .selectAllPendingLookups()
                    .executeAsList()
                    .single()
            assertEquals(1, row.attempts.toInt())
            assertEquals(env.clock.nowMillis() + PendingLookupPolicy.BASE_DELAY_MILLIS, row.next_attempt_at)
        }

    // ---- L8: a code that now belongs to another food retires the old copy ----

    @Test
    fun aCodeThatNowBelongsToAnotherFoodRetiresTheOldCopy() =
        runTest {
            catalog.store(dto(id = "old"), "W/\"1\"")
            env.clock.millis += 61_000
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(dto(id = "new"), "W/\"2\""))
            lookup(this)(CODE)
            advanceUntilIdle()
            assertNull(env.foods.get("old"))
            assertEquals("new", catalog.cachedByGtin14(CODE)?.id)
        }
}

@file:Suppress("MagicNumber")

package app.vyta.shared.catalog

import app.vyta.shared.db.Recipe_items
import app.vyta.shared.diary.DbTest
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CODE = "04601000000012"

private fun yogurt(id: String = "cat-1") =
    CatalogFoodDto(
        id,
        "4601000000012",
        "Йогурт",
        null,
        app.vyta.shared.food
            .Nutrients(100.0, 5.0, 3.0, 15.0),
        "off",
        "approved",
        false,
        1,
        2,
    )

/** The loop that settles deferred codes when the network allows, with virtual time and a fake network. */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogBackgroundTest : DbTest() {
    private val catalog = SqlDelightCatalogRepository(env.database, env.clock, Dispatchers.Unconfined)
    private val pending = SqlDelightPendingLookupStore(env.database, env.clock, Dispatchers.Unconfined)
    private val api = FakeCatalogApi()
    private val online = MutableStateFlow(false)
    private val signedIn = MutableStateFlow(true)
    private val warnings = mutableListOf<String>()
    private val logger =
        object : SyncLogger {
            override fun warn(message: String) {
                warnings += message
            }
        }
    private var signedOutCalls = 0

    private fun TestScope.background(): Pair<LookupBarcode, CatalogBackground> {
        lateinit var background: CatalogBackground
        val lookup =
            LookupBarcode(
                catalog,
                api,
                pending,
                env.clock,
                backgroundScope,
                env.guard,
                onDeferred = { background.nudge() },
            )
        background =
            CatalogBackground(
                ResolvePendingLookups(pending, lookup, catalog),
                HydrateCatalogFoods(catalog, api, env.clock, env.guard),
                PruneCatalogCache(catalog, env.clock),
                pending,
                env.clock,
                logger,
                backgroundScope,
            ) { signedOutCalls++ }
        background.start(online, signedIn)
        runCurrent()
        return lookup to background
    }

    private fun TestScope.pass(millis: Long) {
        env.clock.millis += millis
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun aCodeScannedOfflineIsSettledWhenTheNetworkComesBackWithinAMinute() =
        runTest {
            val (lookup, _) = background()
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Network)
            assertEquals(BarcodeLookup.Deferred(DeferReason.OFFLINE), lookup(CODE))
            runCurrent()
            assertEquals(1L, pending.count()) // offline: nothing is tried

            pass(20_000)
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(yogurt(), "W/\"1\""))
            online.value = true
            runCurrent()

            assertEquals(0L, pending.count())
            assertEquals("cat-1", catalog.cachedByGtin14(CODE)?.id)
        }

    @Test
    fun aDeferralWhileOnlineIsRetriedAfterTheBackoff() =
        runTest {
            online.value = true
            val (lookup, _) = background()
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unavailable(null)) // the scan itself
            assertEquals(BarcodeLookup.Deferred(DeferReason.RETRY_SOON), lookup(CODE))
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unavailable(null)) // the first retry, at once
            runCurrent()
            assertEquals(1L, pending.count())
            assertEquals(2, api.gtinCalls.size)

            // Backed off for a minute: nothing before it ends, a try right after.
            pass(30_000)
            assertEquals(2, api.gtinCalls.size)
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(yogurt(), "W/\"1\""))
            pass(31_000)

            assertEquals(3, api.gtinCalls.size)
            assertEquals(0L, pending.count())
        }

    @Test
    fun afterAPullTheFoodsTheDiaryReferencesAreFetched() =
        runTest {
            val (_, background) = background()
            env.database.recipeQueries.upsertRecipeItem(Recipe_items("ri", "r", "cat-9", 10.0, 1, null))
            api.idsAnswer = { ids -> CatalogResult.Success(FoodsByIdsDto(ids.map { yogurt(it) })) }

            background.afterPull()
            runCurrent()

            assertEquals(listOf(listOf("cat-9")), api.idsCalls)
            assertEquals("cat-9", env.foods.get("cat-9")?.id)
        }

    @Test
    fun aFailingRunIsLoggedAndTheNextOneStillHappens() =
        runTest {
            val (_, background) = background()
            env.database.recipeQueries.upsertRecipeItem(Recipe_items("ri", "r", "cat-9", 10.0, 1, null))
            var calls = 0
            api.idsAnswer = {
                calls++
                if (calls == 1) error("boom") else CatalogResult.Success(FoodsByIdsDto(listOf(yogurt("cat-9"))))
            }

            background.afterPull()
            runCurrent()
            background.afterPull()
            runCurrent()

            assertEquals(2, calls)
            assertEquals(listOf("catalog background run failed: IllegalStateException"), warnings)
            assertEquals("cat-9", env.foods.get("cat-9")?.id)
        }

    @Test
    fun signingOutStopsTheLoopAndForgetsWhatWasRemembered() =
        runTest {
            online.value = true
            background()
            signedIn.value = false
            runCurrent()
            assertEquals(1, signedOutCalls)

            // Signed out: a code that is due is not tried.
            pending.defer(CODE, null)
            pass(120_000)
            assertTrue(api.gtinCalls.isEmpty())
        }

    @Test
    fun aRateLimitRestsTheWholeQueueForTheRequestedTime() =
        runTest {
            online.value = true
            val (_, loop) = background()
            pending.defer(CODE, null)
            pending.defer("04006381333931", null)
            loop.nudge()
            api.gtinAnswers += CatalogResult.Failure(CatalogError.RateLimited(120))
            runCurrent()
            val first = api.gtinCalls.size

            pass(100_000) // still inside the 120 s
            assertEquals(first, api.gtinCalls.size)

            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            pass(21_000)
            assertTrue(api.gtinCalls.size > first)
            assertEquals(0L, pending.count())
        }

    @Test
    fun aScanThatWasRateLimitedKeepsItsCodeWaitingForTheRetryAfter() =
        runTest {
            val (lookup, _) = background()
            api.gtinAnswers += CatalogResult.Failure(CatalogError.Unavailable(90))
            assertEquals(BarcodeLookup.Deferred(DeferReason.RETRY_SOON), lookup(CODE))
            val due = pending.due(10)
            assertEquals(0, due.size) // not due before the 90 s are over
            assertEquals(env.clock.nowMillis() + 90_000, pending.nextDueAt())
        }

    @Test
    fun aFailingQueueReadDoesNotEndTheLoop() =
        runTest {
            online.value = true
            val flaky =
                object : PendingLookupStore by pending {
                    var failures = 1

                    override suspend fun nextDueAt(): Long? {
                        if (failures-- > 0) error("read failed")
                        return pending.nextDueAt()
                    }
                }
            val lookup = LookupBarcode(catalog, api, flaky, env.clock, backgroundScope, env.guard)
            val background =
                CatalogBackground(
                    ResolvePendingLookups(flaky, lookup, catalog),
                    HydrateCatalogFoods(catalog, api, env.clock, env.guard),
                    PruneCatalogCache(catalog, env.clock),
                    flaky,
                    env.clock,
                    logger,
                    backgroundScope,
                )
            background.start(online, signedIn)
            runCurrent()
            assertEquals(listOf("catalog queue read failed: IllegalStateException"), warnings)

            pending.defer(CODE, null)
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            pass(20_000)
            assertEquals(0L, pending.count()) // the loop looked again after the failed read
        }

    @Test
    fun theNextAccountDoesNotInheritThePauseOfTheLastOne() =
        runTest {
            online.value = true
            val (_, loop) = background()
            pending.defer(CODE, null)
            loop.nudge()
            api.gtinAnswers += CatalogResult.Failure(CatalogError.RateLimited(3_600))
            runCurrent()
            assertEquals(1, api.gtinCalls.size) // now resting for an hour

            signedIn.value = false
            runCurrent()
            signedIn.value = true
            runCurrent()
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.NotFound)
            pending.resolved(CODE) // the sign-out wipe emptied the queue; the new account scans the code afresh
            pending.defer(CODE, null)
            loop.nudge()
            pass(2_000)

            assertEquals(2, api.gtinCalls.size) // asked at once, no hour of waiting
        }

    @Test
    fun anOwnFoodFoundWhileRevalidatingAsksForAPullInsteadOfCachingIt() =
        runTest {
            var pulls = 0
            val lookup = LookupBarcode(catalog, api, pending, env.clock, this, env.guard, requestPull = { pulls++ })
            catalog.store(yogurt(), "W/\"1\"")
            env.clock.millis += 61_000
            api.gtinAnswers += CatalogResult.Success(GtinAnswer.Found(yogurt().copy(owned = true), "W/\"2\""))

            lookup(CODE)
            advanceUntilIdle()

            assertEquals(1, pulls)
        }
}

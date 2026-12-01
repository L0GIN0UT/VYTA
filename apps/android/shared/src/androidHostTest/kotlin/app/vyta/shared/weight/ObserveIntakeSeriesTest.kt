@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.cash.turbine.test
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.sync.RecordingSyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObserveIntakeSeriesTest : WeightDbTest() {
    private val logger = RecordingSyncLogger()
    private val source by lazy { SqlDelightIntakeSeriesSource(env.database, Dispatchers.Unconfined, logger) }
    private val series by lazy { ObserveIntakeSeries(source, env.profiles, env.clock) }
    private val from = LocalDate(2026, 3, 8)
    private val to = LocalDate(2026, 3, 10)

    private suspend fun hundredKcalFood() = food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id

    private suspend fun savePlan(
        validFrom: LocalDate,
        kcal: Int,
        id: String,
    ) {
        val plan =
            SavedPlan(
                id = id,
                validFrom = validFrom,
                goalType = GoalType.MAINTAIN,
                rateKgPerWeek = 0.0,
                effectiveRateKgPerWeek = 0.0,
                macros = MacroSettings(),
                bmr = 1700.0,
                tdee = kcal.toDouble(),
                kcalTarget = kcal,
                proteinG = 100,
                fatG = 60,
                carbG = 200,
                belowFloorConfirmed = false,
                targetWeightKg = null,
                createdAt = 1L,
                updatedAt = 1L,
            )
        env.profiles.save(UserProfile(Sex.MALE, 30, validFrom, 180.0, 80.0, ActivityLevel.LIGHT, 1L), plan)
    }

    @Test
    fun everyDayOfTheRangeIsPresentAndOnlyDaysWithConfirmedFoodHaveKcal() =
        runTest {
            add(hundredKcalFood(), 1800.0, LocalDate(2026, 3, 9))

            val days = series(from, to).first()

            assertEquals(listOf(from, LocalDate(2026, 3, 9), to), days.map { it.date })
            assertNull(days[0].eatenKcal)
            assertEquals(1800.0, days[1].eatenKcal)
            assertNull(days[2].eatenKcal)
        }

    @Test
    fun draftsNeverCountAndOnlyTodayIsFlagged() =
        runTest {
            env.driver.execute(
                null,
                "INSERT INTO diary_entries (id, date, meal_slot, grams, nutrients_snapshot, status, created_at, " +
                    "updated_at) VALUES ('draft-1', '2026-03-09', 'lunch', 300, " +
                    "'{\"kcal\":700.0,\"protein\":1.0,\"fat\":1.0,\"carbs\":1.0}', 'draft', 1, 1)",
                0,
            )

            val days = series(from, to).first()

            assertTrue(days.all { it.eatenKcal == null })
            assertEquals(listOf(false, false, true), days.map { it.isToday })
        }

    @Test
    fun theClosedFlagIsCarriedAndTheTargetIsThePlanInForceThatDay() =
        runTest {
            savePlan(LocalDate(2026, 3, 1), 2000, "plan-a")
            savePlan(LocalDate(2026, 3, 10), 2050, "plan-b")
            add(hundredKcalFood(), 1500.0, LocalDate(2026, 3, 9))
            env.diary.setCompleted(LocalDate(2026, 3, 9), true)

            val days = series(from, to).first()

            assertEquals(listOf(2000, 2000, 2050), days.map { it.targetKcal })
            assertEquals(listOf(false, true, false), days.map { it.completed })
        }

    @Test
    fun aDayBeforeTheFirstPlanHasNoTarget() =
        runTest {
            savePlan(LocalDate(2026, 3, 9), 2000, "plan-a")

            assertEquals(listOf(null, 2000, 2000), series(from, to).first().map { it.targetKcal })
        }

    @Test
    fun aDayAboveTheImplausibleCapKeepsItsValueButIsFlagged() =
        runTest {
            val f = hundredKcalFood()
            repeat(4) { add(f, 4000.0, LocalDate(2026, 3, 9)) }
            add(f, 1500.0, to)

            val days = series(from, to).first()

            assertEquals(16_000.0, days[1].eatenKcal)
            assertTrue(days[1].outlier)
            assertFalse(days[2].outlier)
        }

    @Test
    fun aCorruptSnapshotMakesTheDayAGapAndIsLoggedWithoutThePayload() =
        runTest {
            val f = hundredKcalFood()
            add(f, 1000.0, LocalDate(2026, 3, 9))
            env.driver.execute(
                null,
                "INSERT INTO diary_entries (id, date, meal_slot, food_id, grams, nutrients_snapshot, status, " +
                    "created_at, updated_at) VALUES ('bad-1', '2026-03-09', 'lunch', '$f', 100, 'secret-payload', " +
                    "'confirmed', 1, 1)",
                0,
            )

            assertNull(series(from, to).first()[1].eatenKcal)
            assertTrue(logger.messages.none { "secret-payload" in it })
        }

    @Test
    fun anUnreadableSnapshotIsLoggedOncePerDayNotOnEveryEmission() =
        runTest {
            val f = hundredKcalFood()
            env.driver.execute(
                null,
                "INSERT INTO diary_entries (id, date, meal_slot, food_id, grams, nutrients_snapshot, status, " +
                    "created_at, updated_at) VALUES ('bad-1', '2026-03-09', 'lunch', '$f', 100, 'secret-payload', " +
                    "'confirmed', 1, 1)",
                0,
            )
            series(from, to).test {
                awaitItem()
                add(f, 900.0, to) // another emission re-reads the unreadable row
                var latest = awaitItem()
                while (latest[2].eatenKcal == null) latest = awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(1, logger.messages.count { "2026-03-09" in it })
        }

    @Test
    fun theSeriesFollowsNewEntriesWithoutRestart() =
        runTest {
            val f = hundredKcalFood()
            series(from, to).test {
                assertNull(awaitItem()[2].eatenKcal)
                add(f, 900.0, to)
                var latest = awaitItem()
                while (latest[2].eatenKcal == null) latest = awaitItem()
                assertEquals(900.0, latest[2].eatenKcal)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun observePlansListsTheHistoryOldestFirstAndFollowsSaves() =
        runTest {
            env.profiles.observePlans().test {
                assertEquals(emptyList(), awaitItem())
                savePlan(LocalDate(2026, 3, 9), 2000, "plan-a")
                assertEquals(listOf("plan-a"), awaitItem().map { it.id })
                savePlan(LocalDate(2026, 3, 1), 1900, "plan-0")
                assertEquals(listOf("plan-0", "plan-a"), awaitItem().map { it.id })
                cancelAndIgnoreRemainingEvents()
            }
        }
}

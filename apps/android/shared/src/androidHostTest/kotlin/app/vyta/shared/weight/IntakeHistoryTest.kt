@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.DiaryDay
import app.vyta.shared.sync.RecordingSyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntakeHistoryTest : WeightDbTest() {
    private val logger = RecordingSyncLogger()
    private val history by lazy { SqlDelightIntakeHistory(env.database, Dispatchers.Unconfined, logger) }
    private val d1 = LocalDate(2026, 3, 5)
    private val d2 = LocalDate(2026, 3, 6)
    private val from = LocalDate(2026, 3, 1)
    private val to = LocalDate(2026, 3, 9)

    private suspend fun hundredKcalFood() = food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id

    private fun execute(sql: String) {
        env.driver.execute(null, sql, 0)
    }

    private fun day(
        date: LocalDate,
        kcal: Double,
        complete: Boolean = false,
    ) = DiaryDay(date.epochDay(), kcal, complete)

    @Test
    fun entriesOfADayAreSummedAndTheClosedFlagIsCarried() =
        runTest {
            val f = hundredKcalFood()
            add(f, 500.0, d1)
            add(f, 300.0, d1)
            add(f, 2000.0, d2)
            env.diary.setCompleted(d2, true)

            assertEquals(listOf(day(d1, 800.0), day(d2, 2000.0, complete = true)), history.days(from, to))
        }

    @Test
    fun deletedEntriesAndDraftsDoNotCount() =
        runTest {
            val f = hundredKcalFood()
            val kept = add(f, 600.0, d1)
            val deleted = add(f, 900.0, d1)
            execute("UPDATE diary_entries SET deleted_at = updated_at WHERE id = '${deleted.id}'")
            // A photo draft with an estimate in its snapshot: not confirmed data.
            execute(
                "INSERT INTO diary_entries (id, date, meal_slot, grams, nutrients_snapshot, status, created_at, " +
                    "updated_at) VALUES ('draft-1', '$d1', 'lunch', 300, " +
                    "'{\"kcal\":700.0,\"protein\":1.0,\"fat\":1.0,\"carbs\":1.0}', 'draft', 1, 1)",
            )

            assertEquals(listOf(day(d1, 600.0)), history.days(from, to))
            assertEquals(kept.id.isNotEmpty(), true)
        }

    @Test
    fun aDayWithNothingLoggedIsLeftOutEvenWhenMarkedComplete() =
        runTest {
            env.diary.setCompleted(d1, true)

            assertEquals(emptyList(), history.days(from, to))
        }

    @Test
    fun aDayAboveFifteenThousandKcalIsDropped() =
        runTest {
            val f = hundredKcalFood()
            repeat(4) { add(f, 4000.0, d1) }
            add(f, 1500.0, d2)

            assertEquals(listOf(day(d2, 1500.0)), history.days(from, to))
        }

    @Test
    fun aDayWithACorruptSnapshotIsDroppedAndLoggedWithoutThePayload() =
        runTest {
            val f = hundredKcalFood()
            add(f, 1500.0, d1)
            add(f, 1800.0, d2)
            execute(
                "INSERT INTO diary_entries (id, date, meal_slot, food_id, grams, nutrients_snapshot, status, " +
                    "created_at, updated_at) VALUES ('bad-1', '$d1', 'lunch', '$f', 100, 'SECRET-garbage', " +
                    "'confirmed', 1, 1)",
            )

            // Not 1500 kcal and not a smaller day: the whole day is unknown, so it is not used at all.
            assertEquals(listOf(day(d2, 1800.0)), history.days(from, to))
            assertEquals(1, logger.messages.size)
            assertTrue("2026-03-05" in logger.messages.single())
            assertTrue("SECRET" !in logger.messages.single())
        }

    @Test
    fun aRangeOnlyReturnsItsOwnDays() =
        runTest {
            val f = hundredKcalFood()
            add(f, 1000.0, d1)
            add(f, 1000.0, d2)

            assertEquals(listOf(day(d2, 1000.0)), history.days(d2, to))
        }
}

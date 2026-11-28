@file:Suppress("MagicNumber")

package app.vyta.shared.diary

import app.cash.turbine.test
import app.vyta.shared.food.Nutrients
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EPS = 1e-9

class DiaryRepositoryTest : DbTest() {
    @Test
    fun insertWritesRowAndOutboxOpInOneTransaction() =
        runTest {
            val oats = food()
            val before = env.outbox().size

            val entry = add(oats.id, 50.0)

            assertEquals(185.0, entry.snapshot?.kcal ?: -1.0, EPS)
            assertNull(entry.snapshot?.sugar)
            val ops = env.outbox().drop(before)
            assertEquals(1, ops.size)
            assertEquals("diary_entry", ops.single().entity)
            assertEquals(entry.id, ops.single().entity_id)
            assertEquals("upsert", ops.single().op_type)
            assertEquals("pending", ops.single().status)
            assertEquals(0L, ops.single().attempts)
        }

    @Test
    fun failedWriteRollsBackDataAndOutbox() =
        runTest {
            val before = env.outbox().size
            val draft = draftEntry()
            val confirmedWithoutSource = draft.copy(id = env.ids.newId(), status = EntryStatus.CONFIRMED)

            assertFailsWith<Exception> { env.diary.insert(listOf(draft, confirmedWithoutSource)) }

            assertEquals(before, env.outbox().size)
            assertTrue(env.diary.entries(DAY).isEmpty())
        }

    @Test
    fun updateIsNoOpWhenContentUnchanged() =
        runTest {
            val entry = add(food().id, 100.0)
            val before = env.outbox().size
            env.clock.millis += 5000

            val stored = env.diary.update(entry.copy(updatedAt = env.clock.millis))

            assertEquals(entry, stored)
            assertEquals(before, env.outbox().size)
            assertEquals(entry.updatedAt, env.diary.get(entry.id)?.updatedAt)
        }

    @Test
    fun updatedAtIsStrictlyIncreasingEvenWhenClockStandsStill() =
        runTest {
            val entry = add(food().id, 100.0)

            val first = env.diary.update(entry.copy(grams = 110.0, updatedAt = entry.updatedAt))
            val second = env.diary.update(first!!.copy(grams = 120.0, updatedAt = 0))

            assertEquals(entry.updatedAt + 1, first.updatedAt)
            assertEquals(entry.updatedAt + 2, second?.updatedAt)
        }

    @Test
    fun updateOfMissingEntryReturnsNull() =
        runTest {
            val entry = add(food().id, 100.0)
            assertNull(env.diary.update(entry.copy(id = "missing", grams = 5.0)))
        }

    @Test
    fun deleteIsTombstoneExcludedFromReadsAndEnqueuesDelete() =
        runTest {
            val oats = food()
            val keep = add(oats.id, 100.0)
            val gone = add(oats.id, 100.0)

            assertTrue(env.diary.delete(gone.id))
            assertFalse(env.diary.delete(gone.id))

            assertNull(env.diary.get(gone.id))
            assertEquals(listOf(keep.id), env.diary.entries(DAY).map { it.id })
            assertNotNull(env.deletedAt(gone.id))
            val op = env.outbox().last()
            assertEquals("delete", op.op_type)
            assertEquals(gone.id, op.entity_id)
        }

    @Test
    fun tombstonesAreStickyNeitherInsertNorUpdateRevivesThem() =
        runTest {
            val entry = add(food().id, 100.0)
            env.diary.delete(entry.id)
            val ops = env.outbox().size

            env.diary.insert(listOf(entry.copy(grams = 1.0)))

            assertNull(env.diary.get(entry.id))
            assertNull(env.diary.update(entry.copy(grams = 2.0)))
            assertEquals(ops, env.outbox().size)
            assertNotNull(env.deletedAt(entry.id))
        }

    @Test
    fun dayTotalsExcludeDraftsAndRecognizingAndReportMissingFiber() =
        runTest {
            val oats = food()
            val plain = food("Хлеб", Nutrients(250.0, 8.0, 3.0, 50.0))
            add(oats.id, 100.0)
            add(plain.id, 100.0)
            env.diary.insert(
                listOf(
                    draftEntry(status = EntryStatus.DRAFT),
                    draftEntry(status = EntryStatus.RECOGNIZING),
                ),
            )

            val day = env.diary.observeDay(DAY).first()

            assertEquals(4, day.entries.size)
            assertEquals(620.0, day.totals.kcal, EPS)
            assertEquals(2, day.totals.confirmedCount)
            assertEquals(10.0, day.totals.fiber.sum, EPS)
            assertEquals(1, day.totals.fiber.unknown)
            assertNull(day.totals.fiber.exactOrNull)
        }

    @Test
    fun waterIsAppendOnlyAndUndoTombstonesTheLastEntry() =
        runTest {
            val first = env.diary.addWater(DAY, 250)
            env.clock.millis += 1
            val second = env.diary.addWater(DAY, 500)

            assertEquals(
                750,
                env.diary
                    .observeDay(DAY)
                    .first()
                    .waterMl,
            )
            assertEquals(second.id, env.diary.undoLastWater(DAY)?.id)
            assertEquals(
                250,
                env.diary
                    .observeDay(DAY)
                    .first()
                    .waterMl,
            )
            assertEquals(first.id, env.diary.undoLastWater(DAY)?.id)
            assertNull(env.diary.undoLastWater(DAY))
            assertEquals(
                0,
                env.diary
                    .observeDay(DAY)
                    .first()
                    .waterMl,
            )

            val ops = outboxOf("water_entry")
            assertEquals(listOf("upsert", "upsert", "delete", "delete"), ops.map { it.op_type })
            assertTrue(ops.last().payload.contains("\"deleted_at\""))
        }

    @Test
    fun completedFlagLivesInDiaryDayWithOwnTimestampAndIsIdempotent() =
        runTest {
            env.diary.setCompleted(DAY, false)
            assertEquals(0, outboxOf("diary_day").size)

            env.diary.setCompleted(DAY, true)
            env.diary.setCompleted(DAY, true)
            env.diary.setCompleted(DAY, false)

            assertFalse(
                env.diary
                    .observeDay(DAY)
                    .first()
                    .completed,
            )
            val ops = outboxOf("diary_day")
            assertEquals(2, ops.size)
            assertFalse(ops.any { it.payload.contains("water") })
        }

    @Test
    fun observeDayEmitsOnEveryChange() =
        runTest {
            val oats = food()
            env.diary.observeDay(DAY).test {
                assertEquals(0, awaitItem().entries.size)
                val entry = add(oats.id, 100.0)
                assertEquals(1, awaitItem().entries.size)
                env.diary.addWater(DAY, 200)
                assertEquals(200, awaitItem().waterMl)
                env.updateEntry(entry.id, Portion.Grams(200.0))
                assertEquals(740.0, awaitItem().totals.kcal, EPS)
                env.diary.delete(entry.id)
                assertEquals(0, awaitItem().entries.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun corruptSnapshotNeverBreaksTheFlow() =
        runTest {
            val entry = add(food().id, 100.0)
            env.driver.execute(null, "UPDATE diary_entries SET nutrients_snapshot = '{not json'", 0)

            val day = env.diary.observeDay(DAY).first()

            assertEquals(entry.id, day.entries.single().id)
            assertNull(day.entries.single().snapshot)
            assertEquals(0.0, day.totals.kcal, EPS)
        }

    private fun draftEntry(status: EntryStatus = EntryStatus.DRAFT) =
        DiaryEntry(
            id = env.ids.newId(),
            date = DAY,
            mealSlot = MealSlotKeys.LUNCH,
            foodId = null,
            recipeId = null,
            grams = 100.0,
            unitId = null,
            snapshot = null,
            status = status,
            createdAt = 1,
            updatedAt = 1,
        )
}

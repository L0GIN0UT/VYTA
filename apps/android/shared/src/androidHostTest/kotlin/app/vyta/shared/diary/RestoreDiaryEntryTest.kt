package app.vyta.shared.diary

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE_MILLIS = 60_000L

class RestoreDiaryEntryTest : DbTest() {
    private val restore get() = RestoreDiaryEntry(env.diary, env.ids, env.clock)
    private val remove get() = RemoveDiaryEntry(env.diary)

    @Test
    fun removeReturnsWhatWasRemoved() =
        runTest {
            val entry = add(food().id, 250.0)

            val removed = remove(entry.id).successOrFail()

            assertEquals(entry, removed)
            assertNull(env.diary.get(entry.id))
        }

    @Test
    fun removingAMissingEntryIsNotFound() =
        runTest {
            val result = remove("nope")

            assertEquals(DomainError.NotFound("diary_entry", "nope"), (result as DomainResult.Failure).error)
        }

    @Test
    fun restoreCreatesANewEntryBecauseTheTombstoneIsSticky() =
        runTest {
            val entry = add(food().id, 250.0)
            val removed = remove(entry.id).successOrFail()
            env.clock.millis += MINUTE_MILLIS

            val restored = restore(removed).successOrFail()

            assertNotEquals(entry.id, restored.id, "a tombstoned id is never revived")
            assertEquals(entry.grams, restored.grams)
            assertEquals(entry.snapshot, restored.snapshot)
            assertEquals(entry.mealSlot, restored.mealSlot)
            assertEquals(entry.createdAt, restored.createdAt, "keeps its place in the meal")
            assertTrue(restored.updatedAt > restored.createdAt)
            assertNotNull(env.diary.get(restored.id))
            assertNull(env.diary.get(entry.id))
            assertEquals(listOf(restored.id), env.diary.entries(DAY).map { it.id })
        }

    @Test
    fun restoreIntoASlotThatIsNotKnownLocallyStillWorks() =
        runTest {
            val orphan = remove(add(food().id, 100.0).id).successOrFail().copy(mealSlot = "pulled-later")

            val restored = restore(orphan).successOrFail()

            assertEquals("pulled-later", env.diary.get(restored.id)?.mealSlot)
        }

    @Test
    fun removeWaterTombstonesExactlyThatGlassNotTheLatestOne() =
        runTest {
            val first = env.diary.addWater(DAY, 250)
            env.clock.millis += MINUTE_MILLIS
            val second = env.diary.addWater(DAY, 250)

            RemoveWater(env.diary)(first.id).successOrFail()

            assertEquals(
                listOf(second.id),
                env.diary
                    .observeDay(DAY)
                    .first()
                    .water
                    .map { it.id },
            )
            assertEquals(listOf("upsert", "upsert", "delete"), outboxOf("water_entry").map { it.op_type })
        }

    @Test
    fun aGlassThatIsAlreadyTombstonedCountsAsRemovedAndWritesNothing() =
        runTest {
            val glass = env.diary.addWater(DAY, 250)
            RemoveWater(env.diary)(glass.id).successOrFail()
            val opsBefore = outboxOf("water_entry").size

            assertTrue(RemoveWater(env.diary)(glass.id) is DomainResult.Success, "removed elsewhere: the undo is done")
            assertEquals(opsBefore, outboxOf("water_entry").size)
        }

    @Test
    fun aGlassThatNeverExistedIsNotFound() =
        runTest {
            assertTrue(RemoveWater(env.diary)("no-such-glass") is DomainResult.Failure)
        }

    @Test
    fun restoreEnqueuesAnUpsertForTheNewIdOnly() =
        runTest {
            val entry = add(food().id, 100.0)
            val removed = remove(entry.id).successOrFail()

            val restored = restore(removed).successOrFail()

            val ops = outboxOf("diary_entry")
            assertEquals(listOf("upsert", "delete", "upsert"), ops.map { it.op_type })
            assertEquals(restored.id, ops.last().entity_id)
        }
}

@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wires the weight layer on top of the shared in-memory test environment. */
abstract class WeightDbTest : DbTest() {
    private val outboxWriter get() = OutboxWriter(env.database.outboxQueries, env.ids, env.clock)
    protected val weights by lazy {
        SqlDelightWeightRepository(env.database, outboxWriter, env.clock, Dispatchers.Unconfined)
    }
    protected val logWeight by lazy { LogWeight(weights, env.clock) }
    protected val deleteWeight by lazy { DeleteWeight(weights) }

    protected fun weightOps() = env.outbox().filter { it.entity == "weight_entry" }

    internal fun payloadOf(index: Int) =
        VytaJson.decodeFromString(WeightEntryPayload.serializer(), weightOps()[index].payload)

    companion object {
        /** The test clock's "today" (MutableClock starts on 2026-03-10 12:00 UTC). */
        val TODAY = LocalDate(2026, 3, 10)
    }
}

class WeightRepositoryTest : WeightDbTest() {
    @Test
    fun loggingAWeightStoresItAndQueuesOneUpsertKeyedByTheDate() =
        runTest {
            val entry = logWeight(TODAY, 82.4).successOrFail()

            assertEquals(WeightEntry(TODAY, 82.4, env.clock.millis, env.clock.millis), entry)
            assertEquals(listOf(entry), weights.observeAll().first())
            val op = weightOps().single()
            assertEquals("2026-03-10", op.entity_id)
            assertEquals("upsert", op.op_type)
            assertEquals(WeightEntryPayload("2026-03-10", 82.4, entry.createdAt, entry.updatedAt), payloadOf(0))
        }

    @Test
    fun aSecondWeighInOfTheSameDayReplacesTheFirstAndKeepsCreatedAt() =
        runTest {
            val first = logWeight(TODAY, 82.4).successOrFail()
            env.clock.millis += 60_000

            val second = logWeight(TODAY, 81.9).successOrFail()

            assertEquals(listOf(second), weights.observeAll().first())
            assertEquals(first.createdAt, second.createdAt)
            assertTrue(second.updatedAt > first.updatedAt)
            assertEquals(2, weightOps().size)
        }

    @Test
    fun confirmingTheSameWeightAgainStillQueuesAnOpWithANewerUpdatedAt() =
        runTest {
            val first = logWeight(TODAY, 82.4).successOrFail()
            env.clock.millis += 60_000

            val again = logWeight(TODAY, 82.4).successOrFail()

            // An explicit save must be able to beat a concurrent remote delete, so it is a real write.
            assertEquals(first.createdAt, again.createdAt)
            assertTrue(again.updatedAt > first.updatedAt)
            assertEquals(2, weightOps().size)
            assertEquals(again.updatedAt, payloadOf(1).updatedAt)
        }

    @Test
    fun updatedAtStaysStrictlyIncreasingEvenWhenTheClockGoesBack() =
        runTest {
            val first = logWeight(TODAY, 82.4).successOrFail()
            env.clock.millis -= 3_600_000

            val second = logWeight(TODAY, 82.0).successOrFail()

            assertTrue(second.updatedAt > first.updatedAt)
        }

    @Test
    fun deletingTombstonesTheDayQueuesADeleteAndHidesItFromReaders() =
        runTest {
            val entry = logWeight(TODAY, 82.4).successOrFail()
            env.clock.millis += 1_000

            assertIs<DomainResult.Success<Unit>>(deleteWeight(TODAY))

            assertEquals(emptyList(), weights.observeAll().first())
            assertNull(weights.observeLatest().first())
            val deleted = payloadOf(1)
            assertEquals("delete", weightOps()[1].op_type)
            assertEquals(82.4, deleted.weightKg)
            assertEquals(entry.createdAt, deleted.createdAt)
            assertEquals(deleted.updatedAt, deleted.deletedAt)
            assertTrue(deleted.updatedAt > entry.updatedAt)
        }

    @Test
    fun deletingAMissingOrAlreadyDeletedDayIsNotFoundAndQueuesNothing() =
        runTest {
            assertIs<DomainError.NotFound>(assertIs<DomainResult.Failure>(deleteWeight(TODAY)).error)
            logWeight(TODAY, 82.4)
            deleteWeight(TODAY)
            val ops = weightOps().size

            assertIs<DomainResult.Failure>(deleteWeight(TODAY))
            assertEquals(ops, weightOps().size)
        }

    @Test
    fun weighingADeletedDayAgainRevivesItWithTheOriginalCreatedAt() =
        runTest {
            val first = logWeight(TODAY, 82.4).successOrFail()
            env.clock.millis += 1_000
            deleteWeight(TODAY)
            env.clock.millis += 1_000

            val revived = logWeight(TODAY, 80.1).successOrFail()

            assertEquals(listOf(revived), weights.observeAll().first())
            assertEquals(first.createdAt, revived.createdAt)
            val last = payloadOf(2)
            assertNull(last.deletedAt)
            assertEquals(80.1, last.weightKg)
            assertTrue(last.updatedAt > payloadOf(1).updatedAt)
        }

    @Test
    fun entriesUpToAreOrderedByDateAndIgnoreLaterDaysAndTombstones() =
        runTest {
            val days = listOf(LocalDate(2026, 3, 8), LocalDate(2026, 3, 5), LocalDate(2026, 3, 9), TODAY)
            days.forEachIndexed { i, d -> logWeight(d, 80.0 + i) }
            deleteWeight(LocalDate(2026, 3, 9))

            val up = weights.entriesUpTo(LocalDate(2026, 3, 9)).map { it.date }

            assertEquals(listOf(LocalDate(2026, 3, 5), LocalDate(2026, 3, 8)), up)
            assertEquals(TODAY, weights.observeLatest().first()?.date)
        }

    @Test
    fun weightsAreRoundedToTheTenthAndValidated() =
        runTest {
            assertEquals(82.3, logWeight(TODAY, 82.25).successOrFail().weightKg)
            assertEquals(30.0, logWeight(TODAY, 29.96).successOrFail().weightKg)
            assertEquals(300.0, logWeight(TODAY, 300.04).successOrFail().weightKg)
            val ops = weightOps().size

            fun field(result: DomainResult<WeightEntry>) =
                assertIs<DomainError.Invalid>(assertIs<DomainResult.Failure>(result).error).field

            assertEquals(WeightField.WEIGHT, field(logWeight(TODAY, 29.94)))
            assertEquals(WeightField.WEIGHT, field(logWeight(TODAY, 300.06)))
            assertEquals(WeightField.WEIGHT, field(logWeight(TODAY, Double.NaN)))
            assertEquals(WeightField.WEIGHT, field(logWeight(TODAY, Double.POSITIVE_INFINITY)))
            assertEquals(WeightField.WEIGHT, field(logWeight(TODAY, -80.0)))
            assertEquals(ops, weightOps().size)
        }

    @Test
    fun theDateMustNotBeInTheFutureOrBeforeTheServerWindow() =
        runTest {
            fun field(result: DomainResult<WeightEntry>) =
                assertIs<DomainError.Invalid>(assertIs<DomainResult.Failure>(result).error).field

            assertEquals(WeightField.DATE, field(logWeight(LocalDate(2026, 3, 11), 80.0)))
            assertEquals(WeightField.DATE, field(logWeight(LocalDate(1999, 12, 31), 80.0)))
            assertFalse(logWeight(LocalDate(2000, 1, 1), 80.0) is DomainResult.Failure)
            assertTrue(weights.observeAll().first().size == 1)
        }
}

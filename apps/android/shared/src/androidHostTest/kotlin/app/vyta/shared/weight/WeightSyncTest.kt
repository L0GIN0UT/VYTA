@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.VytaJson
import app.vyta.shared.sync.PageResult
import app.vyta.shared.sync.PullApplier
import app.vyta.shared.sync.PullChangeDto
import app.vyta.shared.sync.PullResponse
import app.vyta.shared.sync.PulledRowValidator
import app.vyta.shared.sync.RecordingSyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val USER = "user-1"
private const val WEIGH_DAY = "2026-03-09"
private val DAY_DATE = LocalDate.parse(WEIGH_DAY)

/** Pull application of `weight_entry` rows: day-keyed, plain last-write-wins in both directions. */
class WeightSyncTest : WeightDbTest() {
    private val logger = RecordingSyncLogger()
    private val applier get() = PullApplier(env.database, Dispatchers.Unconfined, logger)

    private fun payload(
        updatedAt: Long,
        kg: Double = 81.0,
        deletedAt: Long? = null,
        date: String = WEIGH_DAY,
    ) = WeightEntryPayload(date, kg, 1, updatedAt, deletedAt)

    private fun change(p: WeightEntryPayload, opId: String = "op-server") =
        PullChangeDto(
            OutboxEntity.WEIGHT_ENTRY.dbValue,
            p.date,
            opId,
            VytaJson.encodeToJsonElement(WeightEntryPayload.serializer(), p).jsonObject,
        )

    private suspend fun pull(vararg changes: PullChangeDto): PageResult {
        env.guard.onLogin(USER)
        return applier.apply(USER, PullResponse(changes.toList(), "c1", false))
    }

    private fun stored() =
        env.database.weightQueries
            .selectAnyByDate(WEIGH_DAY)
            .executeAsOneOrNull()

    @Test
    fun aPulledWeighInIsStoredWithoutTouchingTheOutbox() =
        runTest {
            val result = pull(change(payload(5)))

            assertEquals(PageResult.Applied(1, 0), result)
            assertEquals(
                81.0,
                weights
                    .observeAll()
                    .first()
                    .single()
                    .weightKg,
            )
            assertTrue(env.outbox().isEmpty())
        }

    @Test
    fun aServerTombstoneDeletesTheLocalWeighIn() =
        runTest {
            env.guard.onLogin(USER)
            logWeight(DAY_DATE, 82.0)
            env.database.outboxQueries.deleteByOpId(env.outbox().single().op_id)

            pull(change(payload(updatedAt = 99, deletedAt = 99)))

            assertEquals(emptyList(), weights.observeAll().first())
            assertEquals(99L, stored()?.deleted_at)
        }

    @Test
    fun aNewerServerWeighInRevivesALocalTombstoneOnceTheDeleteHasBeenSent() =
        runTest {
            env.guard.onLogin(USER)
            logWeight(DAY_DATE, 82.0)
            deleteWeight(DAY_DATE)
            env.database.outboxQueries.selectAll(10).executeAsList().forEach {
                env.database.outboxQueries.deleteByOpId(it.op_id)
            }

            pull(change(payload(updatedAt = env.clock.millis + 10_000, kg = 79.5)))

            assertEquals(
                79.5,
                weights
                    .observeAll()
                    .first()
                    .single()
                    .weightKg,
            )
            assertNull(stored()?.deleted_at)
        }

    @Test
    fun aPendingNewerLocalWeighInIsNotOverwrittenByAnOlderServerRow() =
        runTest {
            env.guard.onLogin(USER)
            logWeight(DAY_DATE, 82.0)

            pull(change(payload(updatedAt = 1, kg = 70.0)))

            assertEquals(
                82.0,
                weights
                    .observeAll()
                    .first()
                    .single()
                    .weightKg,
            )
        }

    @Test
    fun aPendingLocalDeleteIsNotUndoneByAnOlderServerRow() =
        runTest {
            env.guard.onLogin(USER)
            logWeight(DAY_DATE, 82.0)
            deleteWeight(DAY_DATE)

            pull(change(payload(updatedAt = 1, kg = 70.0)))

            assertEquals(emptyList(), weights.observeAll().first())
        }

    @Test
    fun invalidPulledRowsAreSkippedAndLogged() =
        runTest {
            val bad =
                listOf(
                    payload(5, kg = 29.9),
                    payload(5, kg = 300.1),
                    payload(5, kg = Double.NaN),
                    payload(5, date = "1999-12-31"),
                    payload(5, date = "2026-02-30"),
                    payload(5, date = "10.03.2026"),
                    WeightEntryPayload(WEIGH_DAY, 80.0, createdAt = 9, updatedAt = 5),
                    WeightEntryPayload(WEIGH_DAY, 80.0, createdAt = 1, updatedAt = 5, deletedAt = 4),
                )
            bad.forEach { assertFalse(PulledRowValidator.weightEntry(it), "should be rejected: $it") }
            assertTrue(PulledRowValidator.weightEntry(payload(5, kg = 30.0)))
            assertTrue(PulledRowValidator.weightEntry(payload(5, kg = 300.0)))

            val result = pull(change(payload(5, kg = 29.9)), change(payload(6, date = "2026-03-08"), "op-2"))

            assertEquals(PageResult.Applied(1, 1), assertIs<PageResult.Applied>(result))
            assertEquals(1, logger.messages.size)
            assertNull(stored())
        }
}

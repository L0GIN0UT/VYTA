package app.vyta.shared.weight

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.Weight_entries
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Local weigh-ins, synced as the `weight_entry` entity. Validation lives in [LogWeight]. */
interface WeightRepository {
    /** Live weigh-ins, oldest first. */
    fun observeAll(): Flow<List<WeightEntry>>

    /** The most recent live weigh-in, or null. */
    fun observeLatest(): Flow<WeightEntry?>

    /** Live weigh-ins up to and including [date], oldest first. */
    suspend fun entriesUpTo(date: LocalDate): List<WeightEntry>

    /**
     * Stores the weigh-in of [date] (replacing that day's earlier one, reviving a deleted day) and queues one outbox
     * op, both in one transaction. Writing the weight the day already has is a no-op and queues nothing.
     * `updatedAt` is strictly greater than the stored one even if the clock went back; `createdAt` of the day's
     * first weigh-in is kept.
     */
    suspend fun upsert(date: LocalDate, weightKg: Double): WeightEntry

    /** Tombstones the weigh-in of [date] and queues a delete op; false when there is none. */
    suspend fun delete(date: LocalDate): Boolean
}

class SqlDelightWeightRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : WeightRepository {
    private val queries get() = database.weightQueries

    override fun observeAll(): Flow<List<WeightEntry>> =
        queries
            .selectLive()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeLatest(): Flow<WeightEntry?> =
        queries
            .selectLatestLive()
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.toDomain() }

    override suspend fun entriesUpTo(date: LocalDate): List<WeightEntry> =
        withContext(dispatcher) { queries.selectLiveUpTo(date.toString()).executeAsList().map { it.toDomain() } }

    override suspend fun upsert(date: LocalDate, weightKg: Double): WeightEntry =
        withContext(dispatcher) {
            database.transactionWithResult {
                val key = date.toString()
                val existing = queries.selectAnyByDate(key).executeAsOneOrNull()
                if (existing != null && existing.deleted_at == null && existing.weight_kg == weightKg) {
                    existing.toDomain()
                } else {
                    val now = clock.nowMillis()
                    val row =
                        Weight_entries(
                            date = key,
                            weight_kg = weightKg,
                            created_at = existing?.created_at ?: now,
                            updated_at = nextUpdatedAt(now, existing?.updated_at),
                            deleted_at = null,
                        )
                    store(row, OutboxOp.UPSERT)
                    row.toDomain()
                }
            }
        }

    override suspend fun delete(date: LocalDate): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val existing = queries.selectAnyByDate(date.toString()).executeAsOneOrNull()
                if (existing == null || existing.deleted_at != null) {
                    false
                } else {
                    val at = nextUpdatedAt(clock.nowMillis(), existing.updated_at)
                    store(existing.copy(updated_at = at, deleted_at = at), OutboxOp.DELETE)
                    true
                }
            }
        }

    private fun store(row: Weight_entries, op: OutboxOp) {
        queries.upsertWeight(row)
        outbox.enqueue(OutboxEntity.WEIGHT_ENTRY, row.date, op, WeightEntryPayload.serializer(), row.toPayload())
    }
}

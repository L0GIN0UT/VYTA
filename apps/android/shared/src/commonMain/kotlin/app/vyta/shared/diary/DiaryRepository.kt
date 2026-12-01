package app.vyta.shared.diary

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.Diary_days
import app.vyta.shared.db.Diary_entries
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.db.Water_entries
import app.vyta.shared.db.opFor
import app.vyta.shared.food.Nutrients
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * Every mutating method writes the data and its outbox operation in one transaction. For an existing row
 * `updated_at` is strictly increasing ([nextUpdatedAt]); a tombstoned id is never revived.
 */
@Suppress("TooManyFunctions") // one entry per way the diary is read or written
interface DiaryRepository {
    /** Inserts new entries; ids that already exist as tombstones are skipped. */
    suspend fun insert(entries: List<DiaryEntry>)

    /**
     * Replaces an existing, non-deleted entry and returns what was stored, or null if it does not exist.
     * Nothing is written (and no op enqueued) when the content is unchanged.
     */
    suspend fun update(entry: DiaryEntry): DiaryEntry?

    suspend fun get(id: String): DiaryEntry?

    /** Tombstones the entry (`deleted_at`); false if it does not exist. */
    suspend fun delete(id: String): Boolean

    /** Non-deleted entries of [date], optionally limited to one meal slot. Includes drafts. */
    suspend fun entries(date: LocalDate, mealSlot: String? = null): List<DiaryEntry>

    /** Appends a water entry of [ml] to [date]. */
    suspend fun addWater(date: LocalDate, ml: Int): WaterEntry

    /** Tombstones the latest non-deleted water entry of [date]; null if there is none. */
    suspend fun undoLastWater(date: LocalDate): WaterEntry?

    /**
     * Tombstones exactly the water entry [id] (undo of one specific glass). A glass that is already tombstoned (for
     * instance removed on another device) is [WaterRemoval.AlreadyGone]; an id that never existed is
     * [WaterRemoval.Missing].
     */
    suspend fun removeWater(id: String): WaterRemoval

    /** No-op if the flag already has the requested value. */
    suspend fun setCompleted(date: LocalDate, completed: Boolean)

    /** Emits again whenever entries, water entries or the completed flag of [date] change. */
    fun observeDay(date: LocalDate): Flow<DiaryDay>

    /** The days between [from] and [to] (inclusive) that have at least one confirmed entry: the dots of a calendar. */
    fun observeDatesWithEntries(from: LocalDate, to: LocalDate): Flow<Set<LocalDate>>

    /** The latest confirmed entry of each of the [limit] most recently eaten foods, newest first. */
    fun observeLastPortions(limit: Int): Flow<List<DiaryEntry>>
}

/** Outcome of removing one specific water entry. */
sealed interface WaterRemoval {
    data class Removed(
        val entry: WaterEntry,
    ) : WaterRemoval

    /** Already tombstoned (removed elsewhere): what the user wanted is true, so an undo counts as done. */
    data object AlreadyGone : WaterRemoval

    data object Missing : WaterRemoval
}

@Serializable
internal data class DiaryEntryPayload(
    val id: String,
    val date: String,
    val mealSlot: String,
    val foodId: String? = null,
    val recipeId: String? = null,
    val grams: Double,
    val unitId: String? = null,
    val nutrientsSnapshot: Nutrients? = null,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Serializable
internal data class DiaryDayPayload(
    val date: String,
    val completed: Boolean,
    val updatedAt: Long,
)

@Serializable
internal data class WaterEntryPayload(
    val id: String,
    val date: String,
    val ml: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Suppress("TooManyFunctions") // one SQL-backed class implements the whole interface by design
class SqlDelightDiaryRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val ids: IdGenerator,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : DiaryRepository {
    private val queries get() = database.diaryQueries

    override suspend fun insert(entries: List<DiaryEntry>) {
        withContext(dispatcher) {
            database.transaction {
                entries.forEach { entry ->
                    val existing = queries.selectEntryAnyById(entry.id).executeAsOneOrNull()
                    if (existing?.deleted_at == null) write(entry.toStoredRow(existing))
                }
            }
        }
    }

    override suspend fun update(entry: DiaryEntry): DiaryEntry? =
        withContext(dispatcher) {
            database.transactionWithResult {
                val existing = queries.selectEntryById(entry.id).executeAsOneOrNull()
                when {
                    existing == null -> null
                    existing.toDomain().copy(updatedAt = entry.updatedAt) == entry -> existing.toDomain()
                    else -> entry.toStoredRow(existing).also { write(it) }.toDomain()
                }
            }
        }

    override suspend fun get(id: String): DiaryEntry? =
        withContext(dispatcher) { queries.selectEntryById(id).executeAsOneOrNull()?.toDomain() }

    override suspend fun delete(id: String): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val row = queries.selectEntryById(id).executeAsOneOrNull()
                if (row != null) {
                    val at = nextUpdatedAt(clock.nowMillis(), row.updated_at)
                    write(row.copy(updated_at = at, deleted_at = at))
                }
                row != null
            }
        }

    private fun DiaryEntry.toStoredRow(existing: Diary_entries?): Diary_entries =
        toRow(deletedAt = null).copy(
            updated_at = nextUpdatedAt(maxOf(clock.nowMillis(), updatedAt), existing?.updated_at),
        )

    private fun write(row: Diary_entries) {
        queries.upsertEntry(row)
        outbox.enqueue(
            OutboxEntity.DIARY_ENTRY,
            row.id,
            opFor(row.deleted_at),
            DiaryEntryPayload.serializer(),
            row.toPayload(),
        )
    }

    override suspend fun entries(date: LocalDate, mealSlot: String?): List<DiaryEntry> =
        withContext(dispatcher) {
            val rows =
                if (mealSlot == null) {
                    queries.selectEntriesByDate(date.toString()).executeAsList()
                } else {
                    queries.selectEntriesByDateAndSlot(date.toString(), mealSlot).executeAsList()
                }
            rows.map { it.toDomain() }
        }

    override suspend fun addWater(date: LocalDate, ml: Int): WaterEntry =
        withContext(dispatcher) {
            database.transactionWithResult {
                val now = clock.nowMillis()
                val row = Water_entries(ids.newId(), date.toString(), ml.toLong(), now, now, null)
                queries.insertWater(row)
                enqueueWater(row)
                row.toDomain()
            }
        }

    override suspend fun undoLastWater(date: LocalDate): WaterEntry? =
        withContext(dispatcher) {
            database.transactionWithResult {
                queries.selectLastWater(date.toString()).executeAsOneOrNull()?.let { last ->
                    val at = nextUpdatedAt(clock.nowMillis(), last.updated_at)
                    queries.tombstoneWater(at, last.id)
                    enqueueWater(last.copy(updated_at = at, deleted_at = at))
                    last.toDomain()
                }
            }
        }

    override suspend fun removeWater(id: String): WaterRemoval =
        withContext(dispatcher) {
            database.transactionWithResult {
                val row = queries.selectWaterAnyById(id).executeAsOneOrNull()
                when {
                    row == null -> {
                        WaterRemoval.Missing
                    }

                    row.deleted_at != null -> {
                        WaterRemoval.AlreadyGone
                    }

                    else -> {
                        val at = nextUpdatedAt(clock.nowMillis(), row.updated_at)
                        queries.tombstoneWater(at, row.id)
                        enqueueWater(row.copy(updated_at = at, deleted_at = at))
                        WaterRemoval.Removed(row.toDomain())
                    }
                }
            }
        }

    private fun enqueueWater(row: Water_entries) {
        outbox.enqueue(
            OutboxEntity.WATER_ENTRY,
            row.id,
            opFor(row.deleted_at),
            WaterEntryPayload.serializer(),
            WaterEntryPayload(row.id, row.date, row.ml.toInt(), row.created_at, row.updated_at, row.deleted_at),
        )
    }

    override suspend fun setCompleted(date: LocalDate, completed: Boolean) {
        withContext(dispatcher) {
            database.transaction {
                val current = queries.selectDay(date.toString()).executeAsOneOrNull()
                if ((current?.completed == 1L) != completed) {
                    val updatedAt = nextUpdatedAt(clock.nowMillis(), current?.updated_at)
                    queries.upsertDay(Diary_days(date.toString(), if (completed) 1L else 0L, updatedAt))
                    outbox.enqueue(
                        OutboxEntity.DIARY_DAY,
                        date.toString(),
                        OutboxOp.UPSERT,
                        DiaryDayPayload.serializer(),
                        DiaryDayPayload(date.toString(), completed, updatedAt),
                    )
                }
            }
        }
    }

    override fun observeDatesWithEntries(from: LocalDate, to: LocalDate): Flow<Set<LocalDate>> =
        queries
            .selectDatesWithEntries(from.toString(), to.toString())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.mapTo(mutableSetOf()) { LocalDate.parse(it) } }

    override fun observeLastPortions(limit: Int): Flow<List<DiaryEntry>> =
        queries
            .selectLastPortions(limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeDay(date: LocalDate): Flow<DiaryDay> =
        combine(
            queries.selectEntriesByDate(date.toString()).asFlow().mapToList(dispatcher),
            queries.selectWaterByDate(date.toString()).asFlow().mapToList(dispatcher),
            queries.selectDay(date.toString()).asFlow().mapToOneOrNull(dispatcher),
        ) { entries, water, day ->
            DiaryDay(
                date = date,
                entries = entries.map { it.toDomain() },
                water = water.map { it.toDomain() },
                completed = day?.completed == 1L,
            )
        }
}

private fun Water_entries.toDomain() = WaterEntry(id, LocalDate.parse(date), ml.toInt(), created_at, updated_at)

private fun DiaryEntry.toRow(deletedAt: Long?) =
    Diary_entries(
        id = id,
        date = date.toString(),
        meal_slot = mealSlot,
        food_id = foodId,
        recipe_id = recipeId,
        grams = grams,
        unit_id = unitId,
        nutrients_snapshot = snapshot?.let { VytaJson.encodeToString(Nutrients.serializer(), it) },
        status = status.dbValue,
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = deletedAt,
    )

/** A corrupt snapshot must not crash a flow: it is treated as missing (and the entry then drops out of totals). */
private fun decodeSnapshot(json: String?): Nutrients? =
    json?.let { runCatching { VytaJson.decodeFromString(Nutrients.serializer(), it) }.getOrNull() }

private fun Diary_entries.toDomain() =
    DiaryEntry(
        id = id,
        date = LocalDate.parse(date),
        mealSlot = meal_slot,
        foodId = food_id,
        recipeId = recipe_id,
        grams = grams,
        unitId = unit_id,
        snapshot = decodeSnapshot(nutrients_snapshot),
        status = EntryStatus.fromDb(status),
        createdAt = created_at,
        updatedAt = updated_at,
    )

private fun Diary_entries.toPayload() =
    DiaryEntryPayload(
        id = id,
        date = date,
        mealSlot = meal_slot,
        foodId = food_id,
        recipeId = recipe_id,
        grams = grams,
        unitId = unit_id,
        nutrientsSnapshot = decodeSnapshot(nutrients_snapshot),
        status = status,
        createdAt = created_at,
        updatedAt = updated_at,
        deletedAt = deleted_at,
    )

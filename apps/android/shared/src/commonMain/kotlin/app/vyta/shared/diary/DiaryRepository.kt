package app.vyta.shared.diary

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.Diary_days
import app.vyta.shared.db.Diary_entries
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.food.Nutrients
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Every mutating method writes the data and its outbox operation in one transaction. */
interface DiaryRepository {
    suspend fun insert(entries: List<DiaryEntry>)

    /** Replaces an existing, non-deleted entry; false if it does not exist. */
    suspend fun update(entry: DiaryEntry): Boolean

    suspend fun get(id: String): DiaryEntry?

    /** Tombstones the entry (`deleted_at`); false if it does not exist. */
    suspend fun delete(id: String): Boolean

    /** Non-deleted entries of [date], optionally limited to one meal slot. Includes drafts. */
    suspend fun entries(date: LocalDate, mealSlot: String? = null): List<DiaryEntry>

    /** Adds [deltaMl] (may be negative) to the day's water, clamped at 0. Returns the new value. */
    suspend fun adjustWater(date: LocalDate, deltaMl: Int): Int

    suspend fun setCompleted(date: LocalDate, completed: Boolean)

    /** Emits again whenever entries, water or the completed flag of [date] change. */
    fun observeDay(date: LocalDate): Flow<DiaryDay>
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
    val waterMl: Int,
    val updatedAt: Long,
)

class SqlDelightDiaryRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : DiaryRepository {
    private val queries get() = database.diaryQueries

    override suspend fun insert(entries: List<DiaryEntry>) {
        withContext(dispatcher) {
            database.transaction { entries.forEach { write(it.toRow(deletedAt = null)) } }
        }
    }

    override suspend fun update(entry: DiaryEntry): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val exists = queries.selectEntryById(entry.id).executeAsOneOrNull() != null
                if (exists) write(entry.toRow(deletedAt = null))
                exists
            }
        }

    override suspend fun get(id: String): DiaryEntry? =
        withContext(dispatcher) { queries.selectEntryById(id).executeAsOneOrNull()?.toDomain() }

    override suspend fun delete(id: String): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val row = queries.selectEntryById(id).executeAsOneOrNull()
                if (row != null) {
                    val now = clock.nowMillis()
                    write(row.copy(updated_at = now, deleted_at = now))
                }
                row != null
            }
        }

    private fun write(row: Diary_entries) {
        queries.upsertEntry(row)
        outbox.enqueue(
            OutboxEntity.DIARY_ENTRY,
            row.id,
            if (row.deleted_at == null) OutboxOp.UPSERT else OutboxOp.DELETE,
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

    override suspend fun adjustWater(date: LocalDate, deltaMl: Int): Int =
        withContext(dispatcher) {
            database.transactionWithResult {
                val current = queries.selectDay(date.toString()).executeAsOneOrNull()
                val water = ((current?.water_ml ?: 0L) + deltaMl).coerceAtLeast(0L)
                writeDay(date, current?.completed == 1L, water)
                water.toInt()
            }
        }

    override suspend fun setCompleted(date: LocalDate, completed: Boolean) {
        withContext(dispatcher) {
            database.transaction {
                val current = queries.selectDay(date.toString()).executeAsOneOrNull()
                writeDay(date, completed, current?.water_ml ?: 0L)
            }
        }
    }

    private fun writeDay(
        date: LocalDate,
        completed: Boolean,
        waterMl: Long,
    ) {
        val now = clock.nowMillis()
        queries.upsertDay(Diary_days(date.toString(), if (completed) 1L else 0L, waterMl, now))
        outbox.enqueue(
            OutboxEntity.DIARY_DAY,
            date.toString(),
            OutboxOp.UPSERT,
            DiaryDayPayload.serializer(),
            DiaryDayPayload(date.toString(), completed, waterMl.toInt(), now),
        )
    }

    override fun observeDay(date: LocalDate): Flow<DiaryDay> =
        combine(
            queries.selectEntriesByDate(date.toString()).asFlow().mapToList(dispatcher),
            queries.selectDay(date.toString()).asFlow().mapToOneOrNull(dispatcher),
        ) { entries, day ->
            DiaryDay(
                date = date,
                entries = entries.map { it.toDomain() },
                waterMl = day?.water_ml?.toInt() ?: 0,
                completed = day?.completed == 1L,
            )
        }
}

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

private fun Diary_entries.toDomain() =
    DiaryEntry(
        id = id,
        date = LocalDate.parse(date),
        mealSlot = meal_slot,
        foodId = food_id,
        recipeId = recipe_id,
        grams = grams,
        unitId = unit_id,
        snapshot = nutrients_snapshot?.let { VytaJson.decodeFromString(Nutrients.serializer(), it) },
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
        nutrientsSnapshot = nutrients_snapshot?.let { VytaJson.decodeFromString(Nutrients.serializer(), it) },
        status = status,
        createdAt = created_at,
        updatedAt = updated_at,
        deletedAt = deleted_at,
    )

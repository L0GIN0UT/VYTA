package app.vyta.shared.diary

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.MealSlotQueries
import app.vyta.shared.db.Meal_slots
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.food.Limits
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Raw storage of meal slots; input validation lives in the meal-slot use cases. */
interface MealSlotRepository {
    /**
     * Seeds the four default slots if absent, with `updated_at = 0` so that any pulled server version
     * (rename, hide, ...) wins last-write-wins over the seed. Idempotent; does not enqueue sync ops.
     */
    suspend fun ensureDefaults()

    /** All slots (including hidden) ordered by `sortOrder`. */
    fun observeSlots(): Flow<List<MealSlot>>

    suspend fun get(key: String): MealSlot?

    suspend fun rename(key: String, name: String): Boolean

    suspend fun setHidden(key: String, hidden: Boolean): Boolean

    /** Applies the order given by [keys]; unknown keys are ignored, slots not listed go last. */
    suspend fun reorder(keys: List<String>)

    /** Adds a custom slot at the end and returns it. */
    suspend fun add(name: String, defaultMinute: Int): MealSlot
}

@Serializable
internal data class MealSlotPayload(
    val key: String,
    val name: String,
    val sortOrder: Int,
    val defaultMinute: Int,
    val hidden: Boolean,
    val updatedAt: Long,
)

class SqlDelightMealSlotRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val ids: IdGenerator,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : MealSlotRepository {
    private val queries get() = database.mealSlotQueries

    override suspend fun ensureDefaults() {
        withContext(dispatcher) {
            database.transaction { queries.seedDefaults() }
        }
    }

    override fun observeSlots(): Flow<List<MealSlot>> =
        queries
            .selectSlots()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun get(key: String): MealSlot? =
        withContext(dispatcher) { queries.selectSlot(key).executeAsOneOrNull()?.toDomain() }

    override suspend fun rename(key: String, name: String): Boolean = modify(key) { it.copy(name = name) }

    override suspend fun setHidden(key: String, hidden: Boolean): Boolean =
        modify(key) { it.copy(hidden = if (hidden) 1L else 0L) }

    private suspend fun modify(key: String, change: (Meal_slots) -> Meal_slots): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val row = queries.selectSlot(key).executeAsOneOrNull()
                val changed = row?.let(change)
                if (row != null && changed != null && changed != row) write(changed.stamped(row))
                row != null
            }
        }

    override suspend fun reorder(keys: List<String>) {
        withContext(dispatcher) {
            database.transaction {
                val rows = queries.selectSlots().executeAsList()
                val rank = keys.withIndex().associate { (index, key) -> key to index }
                val ordered = rows.sortedWith(compareBy({ rank[it.key] ?: Int.MAX_VALUE }, { it.sort_order }))
                ordered.forEachIndexed { index, row ->
                    if (row.sort_order != index.toLong()) write(row.copy(sort_order = index.toLong()).stamped(row))
                }
            }
        }
    }

    override suspend fun add(name: String, defaultMinute: Int): MealSlot =
        withContext(dispatcher) {
            database.transactionWithResult {
                val next =
                    ((queries.selectSlots().executeAsList().maxOfOrNull { it.sort_order } ?: -1L) + 1)
                        .coerceAtMost(Limits.MAX_SORT_ORDER.toLong())
                val row = Meal_slots(ids.newId(), name, next, defaultMinute.toLong(), 0L, clock.nowMillis())
                write(row)
                row.toDomain()
            }
        }

    private fun Meal_slots.stamped(previous: Meal_slots) =
        copy(updated_at = nextUpdatedAt(clock.nowMillis(), previous.updated_at))

    private fun write(row: Meal_slots) {
        queries.upsertSlot(row)
        outbox.enqueue(
            OutboxEntity.MEAL_SLOT,
            row.key,
            OutboxOp.UPSERT,
            MealSlotPayload.serializer(),
            MealSlotPayload(
                row.key,
                row.name,
                row.sort_order.toInt(),
                row.default_minute.toInt(),
                row.hidden == 1L,
                row.updated_at,
            ),
        )
    }
}

private fun Meal_slots.toDomain() = MealSlot(key, name, sort_order.toInt(), default_minute.toInt(), hidden == 1L)

private const val SEED_UPDATED_AT = 0L

/** Inserts the default slots that are missing, with `updated_at = 0` so any server version wins LWW. */
internal fun MealSlotQueries.seedDefaults() {
    DefaultMealSlot.defaults.forEach {
        insertIfAbsent(
            Meal_slots(it.key, it.name, it.sortOrder.toLong(), it.defaultMinute.toLong(), 0L, SEED_UPDATED_AT),
        )
    }
}

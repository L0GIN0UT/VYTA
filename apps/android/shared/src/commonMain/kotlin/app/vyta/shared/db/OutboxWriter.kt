package app.vyta.shared.db

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

@OptIn(ExperimentalSerializationApi::class)
val VytaJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        namingStrategy = JsonNamingStrategy.SnakeCase
    }

enum class OutboxOp(
    val dbValue: String,
) {
    UPSERT("upsert"),
    DELETE("delete"),
}

/** Synced entity kinds; [dbValue] is also the outbox `entity` CHECK list and the wire name. */
enum class OutboxEntity(
    val dbValue: String,
) {
    FOOD("food"),
    FOOD_UNIT("food_unit"),
    FAVORITE("favorite"),
    RECIPE("recipe"),
    RECIPE_ITEM("recipe_item"),
    DIARY_ENTRY("diary_entry"),
    DIARY_DAY("diary_day"),
    WATER_ENTRY("water_entry"),
    MEAL_SLOT("meal_slot"),
    PROFILE("profile"),
    GOAL_PLAN("goal_plan"),
    WEIGHT_ENTRY("weight_entry"),
}

/** `delete` for a tombstoned row, `upsert` otherwise. */
fun opFor(deletedAt: Long?): OutboxOp = if (deletedAt == null) OutboxOp.UPSERT else OutboxOp.DELETE

/**
 * Appends sync operations to the local outbox. Must be called inside the same database transaction
 * as the data write it describes (see repositories); the network push is a separate concern (slice 4.4).
 * The generated `op_id` is the idempotency key sent to the server.
 */
class OutboxWriter(
    private val queries: OutboxQueries,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    fun <T> enqueue(
        entity: OutboxEntity,
        entityId: String,
        op: OutboxOp,
        serializer: KSerializer<T>,
        payload: T,
    ) {
        queries.insertOp(
            op_id = ids.newId(),
            entity = entity.dbValue,
            entity_id = entityId,
            op_type = op.dbValue,
            payload = VytaJson.encodeToString(serializer, payload),
            created_at = clock.nowMillis(),
        )
    }
}

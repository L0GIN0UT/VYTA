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

object OutboxEntity {
    const val FOOD = "food"
    const val FOOD_UNIT = "food_unit"
    const val FAVORITE = "favorite"
    const val RECIPE = "recipe"
    const val RECIPE_ITEM = "recipe_item"
    const val DIARY_ENTRY = "diary_entry"
    const val DIARY_DAY = "diary_day"
    const val MEAL_SLOT = "meal_slot"
}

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
        entity: String,
        entityId: String,
        op: OutboxOp,
        serializer: KSerializer<T>,
        payload: T,
    ) {
        queries.insertOp(
            op_id = ids.newId(),
            entity = entity,
            entity_id = entityId,
            op_type = op.dbValue,
            payload = VytaJson.encodeToString(serializer, payload),
            created_at = clock.nowMillis(),
        )
    }
}

package app.vyta.shared.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

private const val MAX_COOKED_WEIGHT_G = 50_000.0
private const val MAX_WATER_ML = 5_000.0

/**
 * Runs after migration 2.sqm (see `AfterVersion(2)`): that migration clamps recipe weights and water amounts
 * that exceed the new CHECKs, so a PENDING outbox operation still carrying the old value would be rejected by
 * the server and end up dead. This rewrites such payloads to the clamped values. Dead/parked operations are
 * left alone.
 */
fun clampPendingOutboxPayloads(driver: SqlDriver) {
    val rows =
        driver
            .executeQuery(
                null,
                "SELECT op_id, entity, payload FROM outbox " +
                    "WHERE status = 'pending' AND entity IN ('recipe', 'water_entry')",
                { cursor ->
                    val found = mutableListOf<Triple<String, String, String>>()
                    while (cursor.next().value) {
                        found +=
                            Triple(
                                cursor.getString(0).orEmpty(),
                                cursor.getString(1).orEmpty(),
                                cursor.getString(2).orEmpty(),
                            )
                    }
                    QueryResult.Value(found)
                },
                0,
            ).value
    rows.forEach { (opId, entity, payload) ->
        clamped(entity, payload)?.let { fixed ->
            driver.execute(null, "UPDATE outbox SET payload = ? WHERE op_id = ?", 2) {
                bindString(0, fixed)
                bindString(1, opId)
            }
        }
    }
}

private fun clamped(entity: String, payload: String): String? {
    val json = parse(payload) ?: return null
    val (key, max) = if (entity == "recipe") "cooked_weight_g" to MAX_COOKED_WEIGHT_G else "ml" to MAX_WATER_ML
    val value = (json[key] as? JsonPrimitive)?.doubleOrNull
    return if (value != null && value > max) {
        val replacement = if (entity == "recipe") JsonPrimitive(max) else JsonPrimitive(max.toInt())
        VytaJson.encodeToString(JsonObject.serializer(), JsonObject(json + (key to replacement)))
    } else {
        null
    }
}

private fun parse(payload: String): JsonObject? =
    try {
        VytaJson.parseToJsonElement(payload).jsonObject
    } catch (ignored: SerializationException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    }

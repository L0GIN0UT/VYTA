@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the real write paths put on the wire: canonical lowercase UUIDs and well-formed tombstones. */
class WireInvariantsTest : DbTest() {
    private val canonicalUuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    @Test
    fun idsAreCanonicalLowercaseUuidsAndTombstonesHaveEqualTimestamps() =
        runTest {
            val oats = food()
            val entry = add(oats.id, 100.0)
            env.diary.delete(entry.id)
            env.diary.addWater(DAY, 250)
            env.diary.undoLastWater(DAY)
            env.foods.toggleFavorite(oats.id)
            env.foods.toggleFavorite(oats.id)
            env.slots.add("Ночной", 60)

            val ops = env.outbox()
            assertTrue(ops.any { it.op_type == "delete" })
            ops.forEach { op ->
                assertTrue(canonicalUuid.matches(op.op_id), "op_id ${op.op_id}")
                val payload = VytaJson.parseToJsonElement(op.payload).jsonObject
                if (op.entity != "diary_day") assertTrue(canonicalUuid.matches(op.entity_id), op.entity)
                if (op.op_type == "delete") {
                    assertEquals(payload["updated_at"], payload["deleted_at"], "${op.entity} tombstone")
                }
                listOf("id", "food_id", "recipe_id", "unit_id", "key")
                    .mapNotNull { payload[it]?.jsonPrimitive?.content }
                    .filter { it !in setOf("breakfast", "lunch", "dinner", "snack") }
                    .forEach { assertTrue(canonicalUuid.matches(it), "$it in ${op.entity}") }
            }
        }
}

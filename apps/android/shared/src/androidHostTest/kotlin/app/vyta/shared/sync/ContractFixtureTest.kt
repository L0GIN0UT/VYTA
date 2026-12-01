@file:Suppress("MagicNumber", "LongMethod")

package app.vyta.shared.sync

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DiaryDayPayload
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.MealSlotPayload
import app.vyta.shared.diary.WaterEntryPayload
import app.vyta.shared.food.FavoritePayload
import app.vyta.shared.food.FoodPayload
import app.vyta.shared.food.FoodUnitPayload
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.RecipeItemPayload
import app.vyta.shared.food.RecipePayload
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.weight.WeightEntryPayload
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FOOD = "019ab697-e801-7a10-8a10-5f0000000001"
private const val UNIT = "019ab697-e802-7a20-8a20-5f0000000002"
private const val RECIPE = "019ab697-e803-7a30-8a30-5f0000000003"
private const val RECIPE_ITEM = "019ab697-e804-7a40-8a40-5f0000000004"
private const val ENTRY_FOOD = "019ab697-e805-7a50-8a50-5f0000000005"
private const val ENTRY_RECIPE = "019ab697-e806-7a60-8a60-5f0000000006"
private const val ENTRY_DELETED = "019ab697-e807-7a70-8a70-5f0000000007"
private const val WATER = "019ab697-e808-7a80-8a80-5f0000000008"
private const val CUSTOM_SLOT = "019ab697-e809-7a90-8a90-5f0000000009"
private const val PLAN_CUT = "019ab697-e80a-7aa0-8aa0-5f000000000a"
private const val PLAN_MAINTAIN = "019ab697-e80b-7ab0-8ab0-5f000000000b"
private const val DAY = "2025-11-24"
private const val WEIGH_DAY_DELETED = "2025-11-23"

private val snackSnapshot = Nutrients(296.0, 10.4, 5.6, 48.0)

private class Step<T>(
    val entity: OutboxEntity,
    val entityId: String,
    val op: OutboxOp,
    val serializer: KSerializer<T>,
    val payload: T,
)

private fun <T> step(
    entity: OutboxEntity,
    entityId: String,
    op: OutboxOp,
    serializer: KSerializer<T>,
    payload: T,
) = Step(entity, entityId, op, serializer, payload)

/** Same values as `contracts/sync/push-golden.json`, in the same order. */
private fun goldenSteps(): List<Step<*>> =
    listOf(
        step(
            OutboxEntity.FOOD,
            FOOD,
            OutboxOp.UPSERT,
            FoodPayload.serializer(),
            FoodPayload(
                FOOD,
                "4601234567893",
                "Овсянка",
                "Мистраль",
                Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0, sugar = 1.0, salt = 0.01),
                "admin",
                "approved",
                1764000000000,
                1764000000000,
            ),
        ),
        // The request flag goes out only with a save that changed it: true, then false.
        step(
            OutboxEntity.FOOD,
            FOOD,
            OutboxOp.UPSERT,
            FoodPayload.serializer(),
            FoodPayload(
                FOOD,
                "4601234567893",
                "Овсянка",
                "Мистраль",
                Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0, sugar = 1.0, salt = 0.01),
                "admin",
                "approved",
                1764000000000,
                1764000000001,
                shareRequested = true,
            ),
        ),
        step(
            OutboxEntity.FOOD,
            FOOD,
            OutboxOp.UPSERT,
            FoodPayload.serializer(),
            FoodPayload(
                FOOD,
                "4601234567893",
                "Овсянка",
                "Мистраль",
                Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0, sugar = 1.0, salt = 0.01),
                "admin",
                "approved",
                1764000000000,
                1764000000002,
                shareRequested = false,
            ),
        ),
        step(
            OutboxEntity.FOOD_UNIT,
            UNIT,
            OutboxOp.UPSERT,
            FoodUnitPayload.serializer(),
            FoodUnitPayload(UNIT, FOOD, "ложка", 15.0, 1764000000000),
        ),
        step(
            OutboxEntity.FAVORITE,
            FOOD,
            OutboxOp.UPSERT,
            FavoritePayload.serializer(),
            FavoritePayload(FOOD, 1764000010000),
        ),
        step(
            OutboxEntity.RECIPE,
            RECIPE,
            OutboxOp.UPSERT,
            RecipePayload.serializer(),
            RecipePayload(RECIPE, "Каша на молоке", 500.0, 1764000020000, 1764000020000),
        ),
        step(
            OutboxEntity.RECIPE_ITEM,
            RECIPE_ITEM,
            OutboxOp.UPSERT,
            RecipeItemPayload.serializer(),
            RecipeItemPayload(RECIPE_ITEM, RECIPE, FOOD, 200.0, 1764000020000),
        ),
        step(
            OutboxEntity.DIARY_ENTRY,
            ENTRY_FOOD,
            OutboxOp.UPSERT,
            DiaryEntryPayload.serializer(),
            DiaryEntryPayload(
                id = ENTRY_FOOD,
                date = DAY,
                mealSlot = "breakfast",
                foodId = FOOD,
                grams = 150.0,
                unitId = UNIT,
                nutrientsSnapshot = Nutrients(555.0, 19.5, 10.5, 90.0, fiber = 15.0),
                status = "confirmed",
                createdAt = 1764000030000,
                updatedAt = 1764000030000,
            ),
        ),
        step(
            OutboxEntity.DIARY_ENTRY,
            ENTRY_RECIPE,
            OutboxOp.UPSERT,
            DiaryEntryPayload.serializer(),
            DiaryEntryPayload(
                id = ENTRY_RECIPE,
                date = DAY,
                mealSlot = "lunch",
                recipeId = RECIPE,
                grams = 250.0,
                nutrientsSnapshot = Nutrients(370.0, 13.0, 7.0, 60.0),
                status = "confirmed",
                createdAt = 1764000040000,
                updatedAt = 1764000040000,
            ),
        ),
        step(
            OutboxEntity.DIARY_ENTRY,
            ENTRY_DELETED,
            OutboxOp.UPSERT,
            DiaryEntryPayload.serializer(),
            snackEntry(deletedAt = null, updatedAt = 1764000050000),
        ),
        step(
            OutboxEntity.DIARY_ENTRY,
            ENTRY_DELETED,
            OutboxOp.DELETE,
            DiaryEntryPayload.serializer(),
            snackEntry(deletedAt = 1764000060000, updatedAt = 1764000060000),
        ),
        step(
            OutboxEntity.DIARY_DAY,
            DAY,
            OutboxOp.UPSERT,
            DiaryDayPayload.serializer(),
            DiaryDayPayload(DAY, true, 1764000070000),
        ),
        step(
            OutboxEntity.WATER_ENTRY,
            WATER,
            OutboxOp.UPSERT,
            WaterEntryPayload.serializer(),
            WaterEntryPayload(WATER, DAY, 250, 1764000080000, 1764000080000),
        ),
        step(
            OutboxEntity.MEAL_SLOT,
            "breakfast",
            OutboxOp.UPSERT,
            MealSlotPayload.serializer(),
            MealSlotPayload("breakfast", "Завтрак", 0, 480, false, 0),
        ),
        step(
            OutboxEntity.MEAL_SLOT,
            CUSTOM_SLOT,
            OutboxOp.UPSERT,
            MealSlotPayload.serializer(),
            MealSlotPayload(CUSTOM_SLOT, "Тренировка", 4, 1080, true, 1764000090000),
        ),
        step(
            OutboxEntity.FAVORITE,
            FOOD,
            OutboxOp.DELETE,
            FavoritePayload.serializer(),
            FavoritePayload(FOOD, 1764000100000, 1764000100000),
        ),
        step(
            OutboxEntity.PROFILE,
            "self",
            OutboxOp.UPSERT,
            ProfilePayload.serializer(),
            ProfilePayload("male", 30, DAY, 180.0, 82.5, "moderate", 1764000110000),
        ),
        step(
            OutboxEntity.GOAL_PLAN,
            DAY,
            OutboxOp.UPSERT,
            GoalPlanPayload.serializer(),
            GoalPlanPayload(
                PLAN_CUT,
                DAY,
                "cut",
                -0.5,
                -0.5,
                1.8,
                0.9,
                1780.0,
                2759.0,
                2200,
                148,
                74,
                235,
                false,
                75.0,
                1764000120000,
                1764000120000,
            ),
        ),
        step(
            OutboxEntity.GOAL_PLAN,
            "2026-01-15",
            OutboxOp.UPSERT,
            GoalPlanPayload.serializer(),
            GoalPlanPayload(
                PLAN_MAINTAIN,
                "2026-01-15",
                "maintain",
                0.0,
                0.0,
                1.6,
                1.0,
                1760.0,
                2728.0,
                2728,
                132,
                83,
                363,
                false,
                null,
                1764000130000,
                1764000130000,
            ),
        ),
        step(
            OutboxEntity.WEIGHT_ENTRY,
            DAY,
            OutboxOp.UPSERT,
            WeightEntryPayload.serializer(),
            WeightEntryPayload(DAY, 82.4, 1764000140000, 1764000140000),
        ),
        step(
            OutboxEntity.WEIGHT_ENTRY,
            WEIGH_DAY_DELETED,
            OutboxOp.DELETE,
            WeightEntryPayload.serializer(),
            WeightEntryPayload(WEIGH_DAY_DELETED, 82.9, 1764000150000, 1764000160000, 1764000160000),
        ),
    )

private fun snackEntry(deletedAt: Long?, updatedAt: Long) =
    DiaryEntryPayload(
        id = ENTRY_DELETED,
        date = DAY,
        mealSlot = "snack",
        foodId = FOOD,
        grams = 80.0,
        nutrientsSnapshot = snackSnapshot,
        status = "confirmed",
        createdAt = 1764000050000,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

/** Walks up from the test working directory to the repository's shared contract fixture. */
fun findGoldenFile(): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        val candidate = File(dir, "contracts/sync/push-golden.json")
        if (candidate.isFile) return candidate
        dir = dir.parentFile
    }
    error("contracts/sync/push-golden.json not found above ${System.getProperty("user.dir")}")
}

fun readGoldenOps(): JsonArray =
    VytaJson
        .parseToJsonElement(findGoldenFile().readText())
        .jsonObject
        .getValue("ops")
        .jsonArray

/**
 * The shared fixture `contracts/sync/push-golden.json` is the wire contract with the backend: the real
 * client write path ([OutboxWriter] and the payload serializers) must produce exactly these operations.
 */
class ContractFixtureTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { VytaDatabase.Schema.create(it) }
    private val database = VytaDatabase(driver)

    @Test
    fun outboxWriterProducesExactlyTheGoldenOps() {
        val golden = readGoldenOps()
        val queue = ArrayDeque(golden.map { it.jsonObject.str("op_id") })
        val clock =
            object : AppClock {
                override fun nowMillis() = 1764000000000

                override fun timeZone() = TimeZone.UTC
            }
        val writer = OutboxWriter(database.outboxQueries, IdGenerator { queue.removeFirst() }, clock)
        goldenSteps().forEach { writer.enqueue(it) }

        val produced =
            database.outboxQueries.selectAll(100).executeAsList().map { row ->
                JsonObject(
                    mapOf(
                        "op_id" to JsonPrimitive(row.op_id),
                        "entity" to JsonPrimitive(row.entity),
                        "entity_id" to JsonPrimitive(row.entity_id),
                        "op_type" to JsonPrimitive(row.op_type),
                        "payload" to VytaJson.parseToJsonElement(row.payload),
                    ),
                )
            }

        assertEquals(golden.size, produced.size)
        golden.zip(produced).forEachIndexed { index, (expected, actual) ->
            assertEquals(expected, actual, "op #$index differs from the golden fixture")
        }
    }

    @Test
    fun goldenFixtureCoversEveryEntityAndKeepsInvariants() {
        val ops = readGoldenOps().map { it.jsonObject }
        assertEquals(OutboxEntity.entries.map { it.dbValue }.toSet(), ops.map { it.str("entity") }.toSet())
        assertEquals(ops.size, ops.map { it.str("op_id") }.toSet().size)
        ops.forEach { op ->
            val payload = op.getValue("payload").jsonObject
            // The profile is a singleton ("self", no key field); a plan is keyed by its start date, not by its id.
            val entityKey =
                when (op.str("entity")) {
                    "profile" -> null
                    "goal_plan" -> "valid_from"
                    else -> listOf("id", "key", "date", "food_id").first { it in payload }
                }
            if (entityKey == null) {
                assertEquals("self", op.str("entity_id"))
            } else {
                assertEquals(op.str("entity_id"), payload.getValue(entityKey).jsonPrimitive.content)
            }
            val isDelete = op.str("op_type") == "delete"
            assertEquals(isDelete, "deleted_at" in payload)
            if (isDelete) assertEquals(payload["updated_at"], payload["deleted_at"])
            val created = payload["created_at"]?.jsonPrimitive?.contentOrNull?.toLong()
            val updated =
                payload
                    .getValue("updated_at")
                    .jsonPrimitive.content
                    .toLong()
            assertTrue(created == null || created <= updated)
        }
        val deletes = ops.filter { it.str("op_type") == "delete" }.map { it.str("entity") }.toSet()
        assertEquals(setOf("diary_entry", "favorite", "weight_entry"), deletes)
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    private fun <T> OutboxWriter.enqueue(step: Step<T>) =
        enqueue(step.entity, step.entityId, step.op, step.serializer, step.payload)
}

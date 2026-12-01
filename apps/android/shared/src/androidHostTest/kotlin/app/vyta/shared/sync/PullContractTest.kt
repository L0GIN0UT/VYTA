@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.MealSlotPayload
import app.vyta.shared.diary.WaterEntryPayload
import app.vyta.shared.food.FoodPayload
import app.vyta.shared.food.RecipePayload
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.goals.toPayload
import app.vyta.shared.weight.WeightEntryPayload
import app.vyta.shared.weight.toPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `contracts/sync/pull-golden.json` is real server output; every row must apply and read back unchanged. */
class PullContractTest : DbTest() {
    private val logger = RecordingSyncLogger()

    private fun goldenChanges(): List<PullChangeDto> {
        val file = File(findGoldenFile().parentFile, "pull-golden.json")
        val root = VytaJson.parseToJsonElement(file.readText()).jsonObject
        return root.getValue("changes").jsonArray.map { VytaJson.decodeFromJsonElement(PullChangeDto.serializer(), it) }
    }

    private fun <T> payload(
        changes: List<PullChangeDto>,
        entity: String,
        serializer: KSerializer<T>,
    ): List<T> = changes.filter { it.entity == entity }.map { VytaJson.decodeFromJsonElement(serializer, it.data) }

    @Test
    @Suppress("LongMethod")
    fun everyServerRowAppliesAndReadsBackWithEqualContent() =
        runTest {
            env.guard.onLogin("user-1")
            val changes = goldenChanges()
            assertEquals(
                setOf(
                    "food",
                    "food_unit",
                    "favorite",
                    "recipe",
                    "recipe_item",
                    "diary_entry",
                    "diary_day",
                    "water_entry",
                    "meal_slot",
                    "profile",
                    "goal_plan",
                    "weight_entry",
                ),
                changes
                    .map {
                        it.entity
                    }.toSet(),
            )

            val result =
                PullApplier(env.database, Dispatchers.Unconfined, logger)
                    .apply("user-1", PullResponse(changes, "end", false))

            assertEquals(PageResult.Applied(changes.size, 0), result, "no INVALID row")
            assertTrue(logger.messages.isEmpty())
            assertEquals(0, env.outbox().size)

            payload(changes, "diary_entry", DiaryEntryPayload.serializer()).forEach { expected ->
                val row =
                    env.database.diaryQueries
                        .selectEntryAnyById(expected.id)
                        .executeAsOne()
                assertEquals(expected.grams, row.grams)
                assertEquals(expected.mealSlot, row.meal_slot)
                assertEquals(expected.foodId, row.food_id)
                assertEquals(expected.recipeId, row.recipe_id)
                assertEquals(expected.unitId, row.unit_id)
                assertEquals(expected.deletedAt, row.deleted_at)
                assertEquals(expected.updatedAt, row.updated_at)
                assertEquals(expected.createdAt, row.created_at)
                val snapshot =
                    row.nutrients_snapshot?.let {
                        VytaJson.decodeFromString(
                            app.vyta.shared.food.Nutrients
                                .serializer(),
                            it,
                        )
                    }
                assertEquals(expected.nutrientsSnapshot, snapshot)
            }
            payload(changes, "water_entry", WaterEntryPayload.serializer()).forEach { expected ->
                val row =
                    env.database.diaryQueries
                        .selectWaterAnyById(expected.id)
                        .executeAsOne()
                assertEquals(expected.ml.toLong(), row.ml)
                assertEquals(expected.updatedAt, row.updated_at)
            }
            payload(changes, "recipe", RecipePayload.serializer()).forEach { expected ->
                val row =
                    env.database.recipeQueries
                        .selectRecipeAnyById(expected.id)
                        .executeAsOne()
                assertEquals(expected.name, row.name)
                assertEquals(expected.cookedWeightG, row.cooked_weight_g)
            }
            payload(changes, "meal_slot", MealSlotPayload.serializer()).forEach { expected ->
                val row =
                    env.database.mealSlotQueries
                        .selectSlot(expected.key)
                        .executeAsOne()
                assertEquals(expected.name, row.name)
                assertEquals(expected.sortOrder.toLong(), row.sort_order)
                assertEquals(expected.hidden, row.hidden == 1L)
                assertEquals(expected.updatedAt, row.updated_at)
            }
            payload(changes, "food", FoodPayload.serializer()).forEach { expected ->
                val food = env.foods.get(expected.id)
                assertEquals(expected.name, food?.name)
                assertEquals(expected.per100, food?.per100)
                assertEquals(expected.status, food?.status?.dbValue)
                assertEquals("user-1", food?.createdBy)
            }
            payload(changes, "profile", ProfilePayload.serializer()).forEach { expected ->
                assertEquals(
                    expected,
                    env.database.profileQueries
                        .selectProfile()
                        .executeAsOne()
                        .toPayload(),
                )
            }
            payload(changes, "goal_plan", GoalPlanPayload.serializer()).forEach { expected ->
                assertEquals(
                    expected,
                    env.database.profileQueries
                        .selectPlanByValidFrom(expected.validFrom)
                        .executeAsOne()
                        .toPayload(),
                )
            }
            payload(changes, "weight_entry", WeightEntryPayload.serializer()).forEach { expected ->
                assertEquals(
                    expected,
                    env.database.weightQueries
                        .selectAnyByDate(expected.date)
                        .executeAsOne()
                        .toPayload(),
                )
            }
            val favorite = changes.single { it.entity == "favorite" }.data
            assertEquals(
                favorite
                    .getValue("deleted_at")
                    .jsonPrimitive.content
                    .toLong(),
                env.database.foodQueries
                    .selectFavorite(
                        favorite.getValue("food_id").jsonPrimitive.content,
                    ).executeAsOne()
                    .deleted_at,
            )
        }
}

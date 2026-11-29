package app.vyta.shared.db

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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The outbox payloads are the wire contract with `/v1/sync/push`; any change here must be deliberate
 * (and mirrored in the backend and docs/architecture.md section 6).
 */
class PayloadGoldenTest {
    @Test
    fun food() {
        val payload =
            FoodPayload(
                "f1",
                null,
                "Овсянка",
                null,
                Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0),
                "user",
                "pending",
                1,
                2,
            )
        assertEquals(
            """{"id":"f1","name":"Овсянка",""" +
                """"per100":{"kcal":370.0,"protein":13.0,"fat":7.0,"carbs":60.0,"fiber":10.0},""" +
                """"source":"user","status":"pending","created_at":1,"updated_at":2}""",
            VytaJson.encodeToString(FoodPayload.serializer(), payload),
        )
    }

    @Test
    fun foodUnit() {
        assertEquals(
            """{"id":"u1","food_id":"f1","name":"шт","grams":55.0,"updated_at":5}""",
            VytaJson.encodeToString(FoodUnitPayload.serializer(), FoodUnitPayload("u1", "f1", "шт", 55.0, 5)),
        )
        assertEquals(
            """{"id":"u1","food_id":"f1","name":"шт","grams":55.0,"updated_at":6,"deleted_at":6}""",
            VytaJson.encodeToString(FoodUnitPayload.serializer(), FoodUnitPayload("u1", "f1", "шт", 55.0, 6, 6)),
        )
    }

    @Test
    fun favorite() {
        assertEquals(
            """{"food_id":"f1","updated_at":7}""",
            VytaJson.encodeToString(FavoritePayload.serializer(), FavoritePayload("f1", 7)),
        )
    }

    @Test
    fun recipe() {
        assertEquals(
            """{"id":"r1","name":"Плов","cooked_weight_g":500.0,"created_at":1,"updated_at":2}""",
            VytaJson.encodeToString(RecipePayload.serializer(), RecipePayload("r1", "Плов", 500.0, 1, 2)),
        )
    }

    @Test
    fun recipeItem() {
        assertEquals(
            """{"id":"i1","recipe_id":"r1","food_id":"f1","grams":200.0,"updated_at":3}""",
            VytaJson.encodeToString(RecipeItemPayload.serializer(), RecipeItemPayload("i1", "r1", "f1", 200.0, 3)),
        )
    }

    @Test
    fun diaryEntryTombstone() {
        val payload =
            DiaryEntryPayload(
                id = "e1",
                date = "2026-03-10",
                mealSlot = "lunch",
                foodId = "f1",
                grams = 150.0,
                nutrientsSnapshot = Nutrients(555.0, 19.5, 10.5, 90.0, fiber = 15.0),
                status = "confirmed",
                createdAt = 1,
                updatedAt = 3,
                deletedAt = 3,
            )
        assertEquals(
            """{"id":"e1","date":"2026-03-10","meal_slot":"lunch","food_id":"f1","grams":150.0,""" +
                """"nutrients_snapshot":{"kcal":555.0,"protein":19.5,"fat":10.5,"carbs":90.0,"fiber":15.0},""" +
                """"status":"confirmed","created_at":1,"updated_at":3,"deleted_at":3}""",
            VytaJson.encodeToString(DiaryEntryPayload.serializer(), payload),
        )
    }

    @Test
    fun diaryDay() {
        assertEquals(
            """{"date":"2026-03-10","completed":true,"updated_at":9}""",
            VytaJson.encodeToString(DiaryDayPayload.serializer(), DiaryDayPayload("2026-03-10", true, 9)),
        )
    }

    @Test
    fun waterEntry() {
        assertEquals(
            """{"id":"w1","date":"2026-03-10","ml":250,"created_at":1,"updated_at":1}""",
            VytaJson.encodeToString(WaterEntryPayload.serializer(), WaterEntryPayload("w1", "2026-03-10", 250, 1, 1)),
        )
    }

    @Test
    fun mealSlot() {
        assertEquals(
            """{"key":"breakfast","name":"Завтрак","sort_order":0,""" +
                """"default_minute":480,"hidden":false,"updated_at":0}""",
            VytaJson.encodeToString(
                MealSlotPayload.serializer(),
                MealSlotPayload("breakfast", "Завтрак", 0, 480, false, 0),
            ),
        )
    }
}

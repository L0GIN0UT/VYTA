@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddMealSlot
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.RenameMealSlot
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The server rejects longer or malformed names, so the client must refuse them before they reach the outbox. */
class NameLimitsTest : DbTest() {
    private val oats = Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0)
    private val tooLong = "я".repeat(Limits.MAX_NAME_LENGTH + 1)
    private val longest = "я".repeat(Limits.MAX_NAME_LENGTH)

    private fun error(result: DomainResult<*>) = (result as DomainResult.Failure).error

    @Test
    fun foodNameBrandGtinAndUnitNamesAreBounded() =
        runTest {
            assertEquals(
                DomainError.Invalid("name"),
                error(env.saveFood(ManualFoodInput(name = tooLong, per100 = oats))),
            )
            assertEquals(
                DomainError.Invalid("brand"),
                error(env.saveFood(ManualFoodInput(name = "x", brand = tooLong, per100 = oats))),
            )
            assertEquals(
                DomainError.Invalid("gtin"),
                error(env.saveFood(ManualFoodInput(name = "x", gtin = "1".repeat(33), per100 = oats))),
            )
            assertEquals(
                DomainError.Invalid("units"),
                error(
                    env.saveFood(
                        ManualFoodInput(name = "x", per100 = oats, units = listOf(UnitInput(null, tooLong, 5.0))),
                    ),
                ),
            )
            env.saveFood(ManualFoodInput(name = longest, brand = longest, per100 = oats)).successOrFail()
        }

    @Test
    fun recipeNameIsBounded() =
        runTest {
            val oatsFood = food()
            val item = RecipeItemInput(foodId = oatsFood.id, grams = 100.0)
            val save = SaveRecipe(env.recipes, env.foods, env.computeRecipePer100, env.ids, env.clock)

            assertEquals(DomainError.Invalid("name"), error(save(RecipeInput(null, tooLong, 100.0, listOf(item)))))
            save(RecipeInput(null, longest, 100.0, listOf(item))).successOrFail()
        }

    @Test
    fun forbiddenCharactersAreRejectedInEveryTextField() =
        runTest {
            val bad =
                listOf(
                    "a\u0000b",
                    "a\tb",
                    "a\u0085b",
                    "a\u007Fb",
                    "a‮b",
                    "a⁧b",
                    "a\uD800b",
                )
            val item = RecipeItemInput(foodId = food().id, grams = 100.0)
            val save = SaveRecipe(env.recipes, env.foods, env.computeRecipePer100, env.ids, env.clock)
            bad.forEach { text ->
                assertEquals(
                    DomainError.Invalid("name"),
                    error(env.saveFood(ManualFoodInput(name = text, per100 = oats))),
                )
                assertEquals(
                    DomainError.Invalid("brand"),
                    error(env.saveFood(ManualFoodInput(name = "x", brand = text, per100 = oats))),
                )
                assertEquals(
                    DomainError.Invalid("gtin"),
                    error(env.saveFood(ManualFoodInput(name = "x", gtin = text, per100 = oats))),
                )
                val unit = UnitInput(null, text, 5.0)
                assertEquals(
                    DomainError.Invalid("units"),
                    error(env.saveFood(ManualFoodInput(name = "x", per100 = oats, units = listOf(unit)))),
                )
                assertEquals(DomainError.Invalid("name"), error(save(RecipeInput(null, text, 100.0, listOf(item)))))
                assertEquals(DomainError.Invalid("name"), error(AddMealSlot(env.slots, env.gate)(text, 60)))
                assertEquals(
                    DomainError.Invalid("name"),
                    error(RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, text)),
                )
            }
            assertEquals(0, env.outbox().count { it.payload.contains("\\u00") || it.payload.contains("\\ud800") })
        }

    @Test
    fun mealSlotSortOrderNeverExceedsTheServerCap() =
        runTest {
            val last = env.slots.add("Последний", 60)
            env.database.mealSlotQueries.upsertSlot(
                app.vyta.shared.db
                    .Meal_slots(last.key, "Последний", Limits.MAX_SORT_ORDER.toLong(), 60, 0, 5),
            )
            assertEquals(Limits.MAX_SORT_ORDER, env.slots.add("Ещё", 70).sortOrder)
        }

    @Test
    fun namesAreMeasuredInCodePointsNotUtf16Units() =
        runTest {
            val apple = "\uD83C\uDF4E"
            env.saveFood(ManualFoodInput(name = apple.repeat(Limits.MAX_NAME_LENGTH), per100 = oats)).successOrFail()
            assertEquals(
                DomainError.Invalid("name"),
                error(env.saveFood(ManualFoodInput(name = apple.repeat(Limits.MAX_NAME_LENGTH + 1), per100 = oats))),
            )
            val slotName = apple.repeat(Limits.MAX_MEAL_SLOT_NAME_LENGTH)
            AddMealSlot(env.slots, env.gate)(slotName, 60).successOrFail()
            assertEquals(
                DomainError.Invalid("name"),
                error(AddMealSlot(env.slots, env.gate)(apple.repeat(Limits.MAX_MEAL_SLOT_NAME_LENGTH + 1), 60)),
            )
        }
}

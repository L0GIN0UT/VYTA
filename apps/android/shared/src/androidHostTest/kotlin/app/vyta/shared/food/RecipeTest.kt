@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecipeTest : DbTest() {
    private val saveRecipe get() = SaveRecipe(env.recipes, env.foods, env.computeRecipePer100, env.ids, env.clock)

    private fun failure(result: DomainResult<*>): DomainError = (result as DomainResult.Failure).error

    private suspend fun ingredients() =
        food("Рис", Nutrients(350.0, 7.0, 1.0, 78.0)) to food("Курица", Nutrients(120.0, 22.0, 3.0, 0.0))

    @Test
    fun recipeEntryUsesCookedWeightAndStaysEditableAfterSave() =
        runTest {
            val (rice, chicken) = ingredients()
            val saved =
                saveRecipe(
                    RecipeInput(
                        name = "Плов",
                        cookedWeightG = 500.0,
                        items =
                            listOf(
                                RecipeItemInput(foodId = rice.id, grams = 200.0),
                                RecipeItemInput(foodId = chicken.id, grams = 100.0),
                            ),
                    ),
                ).successOrFail()
            val recipe = saved.recipe
            assertEquals(164.0, saved.per100.kcal, 1e-9)
            assertTrue(saved.warnings.isEmpty())

            val entry =
                env
                    .addEntry(
                        AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfRecipe(recipe.id), Portion.Grams(250.0)),
                    ).successOrFail()
            assertEquals(410.0, entry.snapshot?.kcal ?: -1.0, 1e-6)
            assertEquals(recipe.id, entry.recipeId)
            assertNull(entry.foodId)

            val edited =
                saveRecipe(
                    RecipeInput(
                        id = recipe.id,
                        name = "Плов постный",
                        cookedWeightG = 400.0,
                        items = listOf(RecipeItemInput(id = recipe.items.first().id, foodId = rice.id, grams = 200.0)),
                    ),
                ).successOrFail().recipe
            val stored = env.recipes.get(recipe.id)
            assertEquals("Плов постный", stored?.name)
            assertEquals(1, stored?.items?.size)
            assertEquals(edited.createdAt, stored?.createdAt)
            assertEquals(
                410.0,
                env.diary
                    .get(entry.id)
                    ?.snapshot
                    ?.kcal ?: -1.0,
                1e-6,
            )
            assertEquals(
                1,
                env.recipes
                    .observeAll()
                    .first()
                    .size,
            )
            val itemDeletes = outboxOf("recipe_item").filter { it.op_type == "delete" }
            assertEquals(listOf(recipe.items[1].id), itemDeletes.map { it.entity_id })

            assertTrue(env.recipes.delete(recipe.id))
            assertNull(env.recipes.get(recipe.id))
        }

    @Test
    fun recipeEntryWithUnitPortionIsInvalidPortion() =
        runTest {
            val (rice, _) = ingredients()
            val recipe =
                saveRecipe(
                    RecipeInput(
                        name = "Рис",
                        cookedWeightG = 300.0,
                        items = listOf(RecipeItemInput(foodId = rice.id, grams = 100.0)),
                    ),
                ).successOrFail()
                    .recipe
            val result =
                env.addEntry(
                    AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfRecipe(recipe.id), Portion.OfUnit("u", 1.0)),
                )
            assertEquals(DomainError.Invalid("portion"), failure(result))
        }

    @Test
    fun softWarningsForSuspiciousWeightsAndDensity() =
        runTest {
            val (rice, _) = ingredients()
            val fat = food("Масло", Nutrients(901.0, 0.0, 100.0, 0.0))
            val broth = food("Бульон", Nutrients(60.0, 3.0, 0.5, 10.0))
            val low =
                saveRecipe(
                    RecipeInput(
                        name = "A",
                        cookedWeightG = 50.0,
                        items = listOf(RecipeItemInput(foodId = broth.id, grams = 200.0)),
                    ),
                )
            assertTrue(RecipeWarning.CookedWeightTooLow in low.successOrFail().warnings)

            val dense =
                saveRecipe(
                    RecipeInput(
                        name = "B",
                        cookedWeightG = 100.0,
                        items = listOf(RecipeItemInput(foodId = fat.id, grams = 100.0)),
                    ),
                )
            assertTrue(RecipeWarning.TooCalorieDense in dense.successOrFail().warnings)
        }

    @Test
    fun validationAndChildIdChecks() =
        runTest {
            val (rice, _) = ingredients()
            val item = RecipeItemInput(foodId = rice.id, grams = 100.0)
            assertEquals(
                DomainError.Invalid("name"),
                failure(saveRecipe(RecipeInput(name = " ", cookedWeightG = 100.0, items = listOf(item)))),
            )
            assertEquals(
                DomainError.Invalid("cookedWeightG"),
                failure(saveRecipe(RecipeInput(name = "x", cookedWeightG = 0.0, items = listOf(item)))),
            )
            assertEquals(
                DomainError.Invalid("items"),
                failure(saveRecipe(RecipeInput(name = "x", cookedWeightG = 10.0, items = emptyList()))),
            )
            assertEquals(
                DomainError.Invalid("items"),
                failure(saveRecipe(RecipeInput(name = "x", cookedWeightG = 10.0, items = listOf(item.copy(id = ""))))),
            )
            assertEquals(
                DomainError.Invalid("items"),
                failure(
                    saveRecipe(
                        RecipeInput(name = "x", cookedWeightG = 10.0, items = listOf(item.copy(id = "made-up"))),
                    ),
                ),
            )
            assertEquals(
                DomainError.NotFound("food", "nope"),
                failure(
                    saveRecipe(
                        RecipeInput(name = "x", cookedWeightG = 10.0, items = listOf(item.copy(foodId = "nope"))),
                    ),
                ),
            )
            assertEquals(
                DomainError.NotFound("recipe", "nope"),
                failure(saveRecipe(RecipeInput(id = "nope", name = "x", cookedWeightG = 10.0, items = listOf(item)))),
            )
        }

    @Test
    fun resavingUnchangedRecipeWritesNothing() =
        runTest {
            val (rice, _) = ingredients()
            val recipe =
                saveRecipe(
                    RecipeInput(
                        name = "Рис",
                        cookedWeightG = 300.0,
                        items = listOf(RecipeItemInput(foodId = rice.id, grams = 100.0)),
                    ),
                ).successOrFail()
                    .recipe
            val before = env.outbox().size
            env.clock.millis += 1000

            saveRecipe(
                RecipeInput(
                    id = recipe.id,
                    name = "Рис",
                    cookedWeightG = 300.0,
                    items = listOf(RecipeItemInput(recipe.items.single().id, rice.id, 100.0)),
                ),
            ).successOrFail()

            assertEquals(before, env.outbox().size)
        }

    @Test
    fun impossibleDensityIsAnInputErrorAndIngredientGramsAreCapped() =
        runTest {
            val (rice, _) = ingredients()
            val tooDry =
                saveRecipe(
                    RecipeInput(
                        name = "Сухой",
                        cookedWeightG = 100.0,
                        items = listOf(RecipeItemInput(foodId = rice.id, grams = 200.0)),
                    ),
                )
            assertEquals(DomainError.Invalid("cookedWeightG"), failure(tooDry))

            val huge =
                saveRecipe(
                    RecipeInput(
                        name = "Много",
                        cookedWeightG = 9000.0,
                        items = listOf(RecipeItemInput(foodId = rice.id, grams = 5000.1)),
                    ),
                )
            assertEquals(DomainError.Invalid("items"), failure(huge))
            saveRecipe(
                RecipeInput(
                    name = "Ровно",
                    cookedWeightG = 9000.0,
                    items = listOf(RecipeItemInput(foodId = rice.id, grams = 5000.0)),
                ),
            ).successOrFail()
        }

    @Test
    fun cookedWeightAboveTheLimitAndKcalAboveNineHundredTwoAreRejected() =
        runTest {
            val (rice, _) = ingredients()
            val fat = food("Масло", Nutrients(900.0, 0.0, 100.0, 0.0))
            val item = RecipeItemInput(foodId = rice.id, grams = 100.0)
            assertEquals(
                DomainError.Invalid("cookedWeightG"),
                failure(saveRecipe(RecipeInput(name = "x", cookedWeightG = 50_000.1, items = listOf(item)))),
            )
            saveRecipe(RecipeInput(name = "x", cookedWeightG = 50_000.0, items = listOf(item))).successOrFail()
            assertEquals(
                DomainError.Invalid("cookedWeightG"),
                failure(
                    saveRecipe(
                        RecipeInput(
                            name = "y",
                            cookedWeightG = 100.0,
                            items = listOf(RecipeItemInput(foodId = fat.id, grams = 110.0)),
                        ),
                    ),
                ),
            )
        }

    @Test
    fun loggingARecipeSavedBeforeThePlausibilityRuleIsRefused() =
        runTest {
            val (rice, _) = ingredients()
            val legacy = Recipe("legacy", "Старый", 100.0, emptyList(), 1, 1)
            env.recipes.save(
                legacy.copy(items = listOf(RecipeItem("li", "legacy", rice.id, 200.0))),
            )

            val result =
                env.addEntry(
                    AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfRecipe("legacy"), Portion.Grams(100.0)),
                )

            assertEquals(DomainError.Invalid("recipe"), failure(result))
            assertEquals(0, env.diary.entries(DAY).size)
        }

    @Test
    fun rescalingAnEntryKeepsTheSnapshotWithinTheServerBounds() =
        runTest {
            val densest = food("Жир", Nutrients(902.0, 0.0, 100.0, 0.0))
            val entry = add(densest.id, 333.3)
            val grams = 4999.9
            val updated = env.updateEntry(entry.id, Portion.Grams(grams), null).successOrFail()
            val snapshot = updated.snapshot ?: error("snapshot")
            assertTrue(snapshot.kcal <= 9.02 * grams * (1 + 1e-9) + 0.5)
            assertTrue(snapshot.fat <= grams * (1 + 1e-9) + 0.5)
        }

    @Test
    fun deletedRecipeAndItemsUseOneTimestampForDeletedAtAndUpdatedAt() =
        runTest {
            val (rice, _) = ingredients()
            val recipe =
                saveRecipe(
                    RecipeInput(
                        name = "Рис",
                        cookedWeightG = 300.0,
                        items = listOf(RecipeItemInput(foodId = rice.id, grams = 100.0)),
                    ),
                ).successOrFail().recipe
            env.clock.millis += 10

            env.recipes.delete(recipe.id)

            for (op in outboxOf("recipe").takeLast(1) + outboxOf("recipe_item").takeLast(1)) {
                val updated = Regex("\"updated_at\":([0-9]+)").find(op.payload)!!.groupValues[1]
                val deleted = Regex("\"deleted_at\":([0-9]+)").find(op.payload)!!.groupValues[1]
                assertEquals(updated, deleted)
            }
        }
}

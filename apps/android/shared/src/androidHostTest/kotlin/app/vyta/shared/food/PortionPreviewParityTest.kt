@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The card shows what [app.vyta.shared.diary.AddDiaryEntry] will store: the same grams and the same snapshot. */
class PortionPreviewParityTest : DbTest() {
    private val per100 = Nutrients(343.0, 12.6, 3.3, 62.1, fiber = 10.3, sugar = null, salt = 0.05)

    @Test
    fun previewEqualsTheStoredSnapshotForGramsAndForUnits() =
        runTest {
            val saved =
                food("Гречка", per100, units = listOf(UnitInput(name = "ложка", grams = 17.0)))
            val unit = env.foods.units(saved.id).single()
            val portions: List<Pair<Portion, FoodUnit?>> =
                listOf(
                    Portion.Grams(91.0) to null,
                    Portion.Grams(0.3) to null,
                    Portion.Grams(5000.0) to null,
                    Portion.OfUnit(unit.id, 1.0) to unit,
                    Portion.OfUnit(unit.id, 2.5) to unit,
                    Portion.OfUnit(unit.id, 0.1) to unit,
                )

            portions.forEach { (portion, chosen) ->
                val preview = assertNotNull(PortionPreview.of(per100, portion, chosen), "$portion")
                val entry =
                    env
                        .addEntry(
                            AddEntryRequest(DAY, "lunch", EntryTarget.OfFood(saved.id), portion),
                        ).successOrFail()

                assertEquals(entry.grams, preview.grams, "$portion grams")
                assertEquals(entry.snapshot, preview.nutrients, "$portion nutrients")
            }
        }

    @Test
    fun thePreviewIsRejectedExactlyWhenTheUseCaseRejectsThePortion() =
        runTest {
            val saved = food("Гречка", per100, units = listOf(UnitInput(name = "пачка", grams = 800.0)))
            val unit = env.foods.units(saved.id).single()

            listOf(
                Portion.Grams(5000.1) to null,
                Portion.OfUnit(unit.id, 7.0) to unit,
                Portion.Grams(0.0) to null,
            ).forEach { (portion, chosen) ->
                val result = env.addEntry(AddEntryRequest(DAY, "lunch", EntryTarget.OfFood(saved.id), portion))

                assertEquals(
                    result is DomainResult.Failure,
                    PortionPreview.of(per100, portion, chosen) == null,
                    "$portion",
                )
            }
        }

    @Test
    fun aRecipeWithImpossibleValuesIsRefusedByTheCardAndByTheUseCase() =
        runTest {
            val oats = food("Овсянка", Nutrients(400.0, 10.0, 5.0, 70.0))
            // 100 g of oats "cooked" down to 10 g: 4000 kcal per 100 g.
            env.recipes.save(
                Recipe("r1", "Каша", 10.0, listOf(RecipeItem("i1", "r1", oats.id, 100.0)), 1, 1),
            )

            val card = LoadCardItem(env.foods, env.recipes, env.computeRecipePer100)("r1")
            val entry = env.addEntry(AddEntryRequest(DAY, "lunch", EntryTarget.OfRecipe("r1"), Portion.Grams(100.0)))

            assertEquals(DomainResult.Failure(DomainError.Invalid("recipe")), card)
            assertEquals(DomainResult.Failure(DomainError.Invalid("recipe")), entry)
        }
}

package app.vyta.shared.food

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound

data class UnitInput(
    val id: String? = null,
    val name: String,
    val grams: Double,
)

/** [id] null creates a new food, otherwise the existing food is edited. */
data class ManualFoodInput(
    val id: String? = null,
    val name: String,
    val brand: String? = null,
    val gtin: String? = null,
    val per100: Nutrients,
    val units: List<UnitInput> = emptyList(),
)

internal fun Nutrients.isValid(): Boolean =
    listOfNotNull(kcal, protein, fat, carbs, fiber, sugar, salt).all { it.isFinite() && it >= 0.0 }

/** Creates or edits a user-defined food (source `user`, status `pending` until moderated). */
class SaveManualFood(
    private val foods: FoodRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(input: ManualFoodInput): DomainResult<Food> {
        val failure =
            when {
                input.name.isBlank() -> invalid("name")
                !input.per100.isValid() -> invalid("per100")
                input.units.any { it.name.isBlank() || !it.grams.isFinite() || it.grams <= 0.0 } -> invalid("units")
                else -> null
            }
        if (failure != null) return failure
        val existing = input.id?.let { foods.get(it) ?: return notFound("food", it) }
        val now = clock.nowMillis()
        val food =
            Food(
                id = existing?.id ?: ids.newId(),
                gtin = input.gtin?.takeIf { it.isNotBlank() },
                name = input.name.trim(),
                brand = input.brand?.trim()?.takeIf { it.isNotEmpty() },
                per100 = input.per100,
                source = existing?.source ?: FoodSource.USER,
                status = existing?.status ?: FoodStatus.PENDING,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
        val units = input.units.map { FoodUnit(it.id ?: ids.newId(), food.id, it.name.trim(), it.grams) }
        foods.save(food, units)
        return DomainResult.Success(food)
    }
}

class ToggleFavorite(
    private val foods: FoodRepository,
) {
    /** Returns the new favorite state. */
    suspend operator fun invoke(foodId: String): DomainResult<Boolean> =
        if (foods.get(foodId) == null) notFound("food", foodId) else DomainResult.Success(foods.toggleFavorite(foodId))
}

data class RecipeItemInput(
    val id: String? = null,
    val foodId: String,
    val grams: Double,
)

/** [id] null creates a new recipe, otherwise the recipe is edited (items not listed are removed). */
data class RecipeInput(
    val id: String? = null,
    val name: String,
    val cookedWeightG: Double,
    val items: List<RecipeItemInput>,
)

/** Per-100 g nutrients of a recipe from the *current* values of its ingredient foods. */
class ComputeRecipePer100(
    private val foods: FoodRepository,
) {
    suspend operator fun invoke(recipe: Recipe): DomainResult<Nutrients> {
        val ingredients =
            recipe.items.map { item ->
                val food = foods.get(item.foodId) ?: return notFound("food", item.foodId)
                Ingredient(food.per100, item.grams)
            }
        return DomainResult.Success(RecipeMath.per100(ingredients, recipe.cookedWeightG))
    }
}

class SaveRecipe(
    private val recipes: RecipeRepository,
    private val foods: FoodRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(input: RecipeInput): DomainResult<Recipe> {
        val failure =
            when {
                input.name.isBlank() -> invalid("name")
                !input.cookedWeightG.isFinite() || input.cookedWeightG <= 0.0 -> invalid("cookedWeightG")
                input.items.isEmpty() -> invalid("items")
                input.items.any { !it.grams.isFinite() || it.grams <= 0.0 } -> invalid("items")
                else -> null
            }
        if (failure != null) return failure
        input.items.forEach { if (foods.get(it.foodId) == null) return notFound("food", it.foodId) }
        val existing = input.id?.let { recipes.get(it) ?: return notFound("recipe", it) }
        val id = existing?.id ?: ids.newId()
        val now = clock.nowMillis()
        val recipe =
            Recipe(
                id = id,
                name = input.name.trim(),
                cookedWeightG = input.cookedWeightG,
                items = input.items.map { RecipeItem(it.id ?: ids.newId(), id, it.foodId, it.grams) },
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
        recipes.save(recipe)
        return DomainResult.Success(recipe)
    }
}

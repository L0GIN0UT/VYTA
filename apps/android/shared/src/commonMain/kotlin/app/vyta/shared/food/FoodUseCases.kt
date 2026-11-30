package app.vyta.shared.food

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.codePointLength
import app.vyta.shared.common.flatMap
import app.vyta.shared.common.hasForbiddenChars
import app.vyta.shared.common.invalid
import app.vyta.shared.common.isValidName
import app.vyta.shared.common.map
import app.vyta.shared.common.notFound
import app.vyta.shared.db.LocalDataGuard

data class UnitInput(
    val id: String? = null,
    val name: String,
    val grams: Double,
)

/** [id] null creates a new food, otherwise the existing food is edited (see [SaveManualFood]). */
data class ManualFoodInput(
    val id: String? = null,
    val name: String,
    val brand: String? = null,
    val gtin: String? = null,
    val per100: Nutrients,
    val units: List<UnitInput> = emptyList(),
    /** Offer the food to the shared catalog; null keeps the stored choice (false for a new food). */
    val shareRequested: Boolean? = null,
)

sealed interface FoodWarning {
    /** Label kcal differs from 4P + 4C + 9F by more than max(20 kcal, 20%); the user should double-check. */
    data object KcalMismatch : FoodWarning
}

/** [copiedFromId] is set when an edit of a non-user food produced a new user-owned copy. */
data class SavedFood(
    val food: Food,
    val warnings: List<FoodWarning>,
    val copiedFromId: String? = null,
)

private fun validate(input: ManualFoodInput): DomainResult.Failure? =
    when {
        input.id?.isBlank() == true -> {
            invalid("id")
        }

        else -> {
            validateText(input) ?: NutrientPlausibility.violation(input.per100)?.let { invalid(it) }
                ?: validateUnits(input.units)
        }
    }

private fun invalidGtin(gtin: String): Boolean =
    gtin.trim().codePointLength() > Limits.MAX_GTIN_LENGTH || gtin.hasForbiddenChars()

private fun validateText(input: ManualFoodInput): DomainResult.Failure? =
    when {
        !isValidName(input.name, Limits.MAX_NAME_LENGTH) -> {
            invalid("name")
        }

        input.brand?.let { it.isNotBlank() && !isValidName(it, Limits.MAX_NAME_LENGTH) } == true -> {
            invalid("brand")
        }

        input.gtin?.let(::invalidGtin) == true -> {
            invalid("gtin")
        }

        else -> {
            null
        }
    }

private fun validateUnits(units: List<UnitInput>): DomainResult.Failure? =
    if (units.any { !validUnit(it) }) invalid("units") else null

private fun validUnit(unit: UnitInput): Boolean =
    isValidName(unit.name, Limits.MAX_NAME_LENGTH) &&
        unit.id?.isBlank() != true &&
        unit.grams.isFinite() &&
        unit.grams > 0.0 &&
        unit.grams <= Limits.MAX_UNIT_GRAMS

/**
 * Creates or edits a user-defined food (source `user`, private unless the author offers it to the shared catalog,
 * see [CatalogSharing] and ADR-0013).
 *
 * Catalog protection: only the user's own foods (origin local, source USER, `created_by` = the current local owner)
 * are edited in place. Editing any other food (OFF/ADMIN, a cached catalog food, another user's) creates a new USER
 * copy owned by the current user (new id, private). Editing shared content sends the food back to review. (The
 * server additionally ignores client-sent source/status/created_by and derives the status itself.)
 * Provided unit ids must belong to the edited food.
 */
class SaveManualFood(
    private val foods: FoodRepository,
    private val guard: LocalDataGuard,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(input: ManualFoodInput): DomainResult<SavedFood> {
        validate(input)?.let { return it }
        return load(input.id).flatMap { existing -> save(input, existing) }
    }

    private suspend fun load(id: String?): DomainResult<Food?> =
        if (id ==
            null
        ) {
            DomainResult.Success(null)
        } else {
            foods.get(id)?.let { DomainResult.Success(it) }
                ?: notFound("food", id)
        }

    private suspend fun save(input: ManualFoodInput, existing: Food?): DomainResult<SavedFood> {
        val owner = guard.ownerUserId()
        val copy = existing != null && !existing.isOwnedBy(owner)
        val food = build(input, existing.takeUnless { copy }, owner, clock.nowMillis())
        return resolveUnits(food.id, input.units, existing, reuseIds = !copy).map { units ->
            foods.save(food, units)
            val warnings =
                listOfNotNull(FoodWarning.KcalMismatch.takeIf { NutrientPlausibility.kcalMismatch(food.per100) })
            SavedFood(food, warnings, copiedFromId = existing?.id.takeIf { copy })
        }
    }

    private fun build(
        input: ManualFoodInput,
        edited: Food?,
        owner: String?,
        now: Long,
    ): Food {
        val candidate =
            Food(
                id = edited?.id ?: ids.newId(),
                gtin = input.gtin?.trim()?.takeIf { it.isNotEmpty() },
                name = input.name.trim(),
                brand = input.brand?.trim()?.takeIf { it.isNotEmpty() },
                per100 = input.per100,
                source = FoodSource.USER,
                status = FoodStatus.PRIVATE,
                createdAt = edited?.createdAt ?: now,
                updatedAt = now,
                createdBy = owner,
            )
        val share = input.shareRequested ?: edited?.shareRequested ?: false
        val status =
            CatalogSharing.deriveStatus(
                stored = edited?.let { StoredShare(it.status, it.shareRequested) },
                contentChanged = edited != null && CatalogSharing.contentChanged(edited, candidate),
                share = share,
            )
        return candidate.copy(status = status, shareRequested = share)
    }

    /**
     * Provided unit ids must belong to [existing] (the edited food, or the original of a copy). They are kept
     * when editing in place ([reuseIds]) and replaced by new ids for a copy.
     */
    private suspend fun resolveUnits(
        foodId: String,
        inputs: List<UnitInput>,
        existing: Food?,
        reuseIds: Boolean,
    ): DomainResult<List<FoodUnit>> {
        val owned = existing?.let { foods.units(it.id).map { unit -> unit.id }.toSet() }.orEmpty()
        return if (inputs.any { it.id != null && it.id !in owned }) {
            invalid("units")
        } else {
            DomainResult.Success(
                inputs.map { FoodUnit(unitId(it, reuseIds), foodId, it.name.trim(), it.grams) },
            )
        }
    }

    private fun unitId(input: UnitInput, reuse: Boolean): String = if (reuse) input.id ?: ids.newId() else ids.newId()
}

/**
 * Offers the user's own food to the shared catalog, or takes it back ("withdraw", also after approval). Works
 * offline: the new status is derived locally by [CatalogSharing] and the change is queued like any other edit.
 * Foods that are not the user's own (catalog cache, other authors) cannot be shared: not found.
 */
class SetCatalogSharing(
    private val foods: FoodRepository,
    private val guard: LocalDataGuard,
) {
    private suspend fun apply(food: Food, share: Boolean): Food {
        val status = CatalogSharing.deriveStatus(StoredShare(food.status, food.shareRequested), false, share)
        val updated = food.copy(status = status, shareRequested = share)
        foods.save(updated, foods.units(food.id))
        return foods.get(food.id) ?: updated
    }

    suspend operator fun invoke(foodId: String, share: Boolean): DomainResult<Food> {
        val food = foods.get(foodId)
        return if (food == null || !food.isOwnedBy(guard.ownerUserId())) {
            notFound("food", foodId)
        } else {
            if (share && food.status == FoodStatus.REJECTED) {
                // A rejected food keeps its request flag; offering it again goes through "withdrawn" so that the
                // server (which only reviews on a new request) sees the flag change, both in one transaction.
                foods.resubmit(food.copy(status = FoodStatus.PENDING, shareRequested = true))
                DomainResult.Success(foods.get(foodId) ?: food)
            } else {
                DomainResult.Success(apply(food, share))
            }
        }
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

sealed interface RecipeWarning {
    /** Cooked weight is below 30% of the raw ingredient weight: probably a typo. */
    data object CookedWeightTooLow : RecipeWarning

    /** More than 900 kcal per 100 g of the finished dish (above 902 is rejected as impossible). */
    data object TooCalorieDense : RecipeWarning
}

data class SavedRecipe(
    val recipe: Recipe,
    val per100: Nutrients,
    val warnings: List<RecipeWarning>,
)

/** Per-100 g nutrients of a recipe from the *current* values of its ingredient foods. */
class ComputeRecipePer100(
    private val foods: FoodRepository,
) {
    suspend operator fun invoke(recipe: Recipe): DomainResult<Nutrients> {
        val ingredients = recipe.items.map { item -> foods.get(item.foodId)?.let { Ingredient(it.per100, item.grams) } }
        val missing = recipe.items.indices.firstOrNull { ingredients[it] == null }
        return if (missing != null) {
            notFound("food", recipe.items[missing].foodId)
        } else {
            DomainResult.Success(RecipeMath.per100(ingredients.filterNotNull(), recipe.cookedWeightG))
        }
    }
}

private fun validate(input: RecipeInput): DomainResult.Failure? =
    when {
        !isValidName(input.name, Limits.MAX_NAME_LENGTH) -> {
            invalid("name")
        }

        input.id?.isBlank() == true -> {
            invalid("id")
        }

        !input.cookedWeightG.isFinite() || input.cookedWeightG <= 0.0 ||
            input.cookedWeightG > Limits.MAX_COOKED_WEIGHT_G -> {
            invalid("cookedWeightG")
        }

        input.items.isEmpty() -> {
            invalid("items")
        }

        input.items.any {
            !it.grams.isFinite() || it.grams <= 0.0 || it.grams > Limits.MAX_ENTRY_GRAMS ||
                it.id?.isBlank() == true
        } -> {
            invalid("items")
        }

        else -> {
            null
        }
    }

private const val MIN_COOKED_RATIO = 0.3
private const val MAX_RECIPE_KCAL_PER_100G = 900.0

class SaveRecipe(
    private val recipes: RecipeRepository,
    private val foods: FoodRepository,
    private val computePer100: ComputeRecipePer100,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(input: RecipeInput): DomainResult<SavedRecipe> {
        validate(input)?.let { return it }
        return load(input.id).flatMap { existing ->
            checkItems(input, existing).flatMap { buildAndSave(input, existing) }
        }
    }

    private suspend fun load(id: String?): DomainResult<Recipe?> =
        if (id ==
            null
        ) {
            DomainResult.Success(null)
        } else {
            recipes.get(id)?.let { DomainResult.Success(it) }
                ?: notFound("recipe", id)
        }

    private suspend fun checkItems(input: RecipeInput, existing: Recipe?): DomainResult<Unit> {
        val knownIds =
            existing
                ?.items
                ?.map { it.id }
                .orEmpty()
                .toSet()
        val missingFood = input.items.firstOrNull { foods.get(it.foodId) == null }
        return when {
            missingFood != null -> notFound("food", missingFood.foodId)
            input.items.any { it.id != null && it.id !in knownIds } -> invalid("items")
            else -> DomainResult.Success(Unit)
        }
    }

    private suspend fun buildAndSave(input: RecipeInput, existing: Recipe?): DomainResult<SavedRecipe> {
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
        return computePer100(recipe).flatMap { per100 ->
            // Per-100 g values beyond physical limits mean the cooked weight is wrong: an input error, not a warning.
            if (NutrientPlausibility.violation(per100) != null) {
                invalid("cookedWeightG")
            } else {
                recipes.save(recipe)
                DomainResult.Success(SavedRecipe(recipe, per100, warnings(recipe, per100)))
            }
        }
    }

    private fun rawWeight(recipe: Recipe) = recipe.items.sumOf { it.grams }

    private fun warnings(recipe: Recipe, per100: Nutrients): List<RecipeWarning> =
        listOfNotNull(
            RecipeWarning.CookedWeightTooLow.takeIf { recipe.cookedWeightG < MIN_COOKED_RATIO * rawWeight(recipe) },
            RecipeWarning.TooCalorieDense.takeIf { per100.kcal > MAX_RECIPE_KCAL_PER_100G },
        )
}

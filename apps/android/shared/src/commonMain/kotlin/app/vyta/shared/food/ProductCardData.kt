package app.vyta.shared.food

import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.flatMap
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.goals.ObservePlanFor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/**
 * What the product card shows and logs: a catalog/own food with its household units, or a recipe of the user
 * (grams only; its per-100 g values come from the current ingredients).
 */
sealed interface CardItem {
    val id: String
    val name: String
    val per100: Nutrients

    data class OfFood(
        val food: Food,
        val units: List<FoodUnit>,
    ) : CardItem {
        override val id: String get() = food.id
        override val name: String get() = food.name
        override val per100: Nutrients get() = food.per100
    }

    data class OfRecipe(
        val recipe: Recipe,
        override val per100: Nutrients,
    ) : CardItem {
        override val id: String get() = recipe.id
        override val name: String get() = recipe.name
    }
}

/**
 * Resolves the id carried by the card route. Ids are UUIDs, so a food id never collides with a recipe id: the
 * route does not need to say which kind it is.
 */
class LoadCardItem(
    private val foods: FoodRepository,
    private val recipes: RecipeRepository,
    private val computePer100: ComputeRecipePer100,
) {
    suspend operator fun invoke(id: String): DomainResult<CardItem> {
        val food = foods.get(id)
        val recipe = if (food == null) recipes.get(id) else null
        return when {
            food != null -> DomainResult.Success(CardItem.OfFood(food, foods.units(id)))
            recipe != null -> computePer100(recipe).flatMap { cardOf(recipe, it) }
            else -> notFound("food", id)
        }
    }
}

/** Same refusal as AddDiaryEntry: impossible per-100 g values (a wrong cooked weight) are not offered. */
private fun cardOf(recipe: Recipe, per100: Nutrients): DomainResult<CardItem> =
    if (NutrientPlausibility.violation(per100) !=
        null
    ) {
        invalid("recipe")
    } else {
        DomainResult.Success(CardItem.OfRecipe(recipe, per100))
    }

class ObserveFavoriteIds(
    private val foods: FoodRepository,
) {
    operator fun invoke(): Flow<Set<String>> = foods.observeFavoriteIds()
}

/** The meal slots a food can be logged into: the ones the user has not hidden, in their order. */
class ObserveLoggableSlots(
    private val slots: MealSlotRepository,
) {
    operator fun invoke(): Flow<List<MealSlot>> = slots.observeSlots().map { all -> all.filterNot { it.hidden } }
}

/** Plan and confirmed intake of a day: the basis of "после записи останется N". */
data class DayBudget(
    /** Kcal goal of the plan in force on the day; null without a plan. */
    val planKcal: Int?,
    /** Confirmed kcal eaten that day, exact. Drafts do not count. */
    val eatenKcal: Double,
)

class ObserveDayBudget(
    private val planFor: ObservePlanFor,
    private val day: ObserveDay,
) {
    operator fun invoke(date: LocalDate): Flow<DayBudget> =
        combine(planFor(date), day(date)) { plan, diaryDay -> DayBudget(plan?.kcalTarget, diaryDay.totals.kcal) }
}

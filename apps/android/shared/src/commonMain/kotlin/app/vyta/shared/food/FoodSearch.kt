package app.vyta.shared.food

import app.vyta.shared.common.DomainResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Where the search looks: everything, what was eaten lately, favorites, or the user's own recipes. */
enum class SearchTab { ALL, RECENT, FAVORITES, RECIPES }

enum class ListedKind { FOOD, RECIPE }

/** One row of the search list; [kcalPer100] is exact (round for display only). */
data class FoodListItem(
    val id: String,
    val kind: ListedKind,
    val name: String,
    val brand: String?,
    val kcalPer100: Double,
    val isFavorite: Boolean,
    /** A row of the shared catalog that is not saved on the phone yet (tapping it caches the food first). */
    val isCatalog: Boolean = false,
    /** For a catalog row: the data come from Open Food Facts (otherwise from the VYTA catalog). */
    val fromOpenFoodFacts: Boolean = false,
)

/**
 * The rows of the search screen for [query] on a [SearchTab], live: they follow new diary entries, favorites and
 * edited foods. Local data only; the remote catalog joins this chain with the catalog client slice.
 *
 * - ALL: foods matching the query (names starting with it first), then matching recipes; with a blank query the
 *   recently eaten foods, so an empty search box is still useful.
 * - RECENT / FAVORITES: those foods, narrowed by the query; RECIPES: recipes narrowed by the query.
 * - Hidden and rejected foods are never offered. A recipe whose ingredient is gone is left out, not an error.
 * - Ё and е, case and LIKE wildcards behave like in [FoodRepository.observeSearch].
 */
class ObserveFoodSearch(
    private val foods: FoodRepository,
    private val recipes: RecipeRepository,
    private val computePer100: ComputeRecipePer100,
) {
    operator fun invoke(query: String, tab: SearchTab): Flow<List<FoodListItem>> {
        val key = normalizeSearchText(query)
        return combine(foodsFor(query, key, tab), recipesFor(key, tab), foods.observeFavoriteIds()) {
            foodRows,
            recipeRows,
            favorites,
            ->
            foodRows.filter { it.status.isOffered() }.map { it.toItem(it.id in favorites) } + recipeRows
        }
    }

    private fun foodsFor(
        query: String,
        key: String,
        tab: SearchTab,
    ): Flow<List<Food>> =
        when (tab) {
            SearchTab.ALL -> if (key.isEmpty()) foods.observeRecent() else foods.observeSearch(query)
            SearchTab.RECENT -> foods.observeRecent().map { rows -> rows.filter { it.matches(key) } }
            SearchTab.FAVORITES -> foods.observeFavorites().map { rows -> rows.filter { it.matches(key) } }
            SearchTab.RECIPES -> flowOf(emptyList())
        }

    private fun recipesFor(key: String, tab: SearchTab): Flow<List<FoodListItem>> =
        when {
            tab == SearchTab.RECIPES || (tab == SearchTab.ALL && key.isNotEmpty()) -> {
                recipes.observeAll().map { rows ->
                    rows.filter { normalizeSearchText(it.name).contains(key) }.mapNotNull { it.toItem() }
                }
            }

            else -> {
                flowOf(emptyList())
            }
        }

    private suspend fun Recipe.toItem(): FoodListItem? =
        (computePer100(this) as? DomainResult.Success)?.let {
            FoodListItem(id, ListedKind.RECIPE, name, brand = null, kcalPer100 = it.value.kcal, isFavorite = false)
        }
}

private fun FoodStatus.isOffered() = this != FoodStatus.HIDDEN && this != FoodStatus.REJECTED

private fun Food.matches(key: String) = normalizeSearchText(listOfNotNull(name, brand).joinToString(" ")).contains(key)

private fun Food.toItem(favorite: Boolean) = FoodListItem(id, ListedKind.FOOD, name, brand, per100.kcal, favorite)

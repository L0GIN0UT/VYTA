@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FoodSearchTest : DbTest() {
    private val search get() = ObserveFoodSearch(env.foods, env.recipes, env.computeRecipePer100)

    private suspend fun names(query: String, tab: SearchTab = SearchTab.ALL) =
        search(query, tab).first().map { it.name }

    private suspend fun seed(
        name: String,
        status: FoodStatus,
        source: FoodSource = FoodSource.OFF,
    ): Food {
        val food = Food("seed-$name", null, name, null, Nutrients(100.0, 1.0, 1.0, 1.0), source, status, 1, 1)
        env.foods.save(food, emptyList())
        return food
    }

    @Test
    fun yoAndYeAreTheSameLetterInTheQuery() =
        runTest {
            food("Зелёный горошек")

            assertEquals(listOf("Зелёный горошек"), names("зеленый"))
            assertEquals(listOf("Зелёный горошек"), names("ЗЕЛЁНЫЙ"))
        }

    @Test
    fun namesThatStartWithTheQueryComeBeforeOtherMatches() =
        runTest {
            food("Хлебцы гречневые")
            food("Гречка отварная")
            food("Каша гречневая")

            assertEquals(listOf("Гречка отварная", "Каша гречневая", "Хлебцы гречневые"), names("греч").sorted())
            assertEquals("Гречка отварная", names("греч").first())
        }

    @Test
    fun hiddenAndRejectedFoodsAreNeverOffered() =
        runTest {
            seed("Каша скрытая", FoodStatus.HIDDEN)
            seed("Каша отклонённая", FoodStatus.REJECTED, FoodSource.USER)
            seed("Каша одобренная", FoodStatus.APPROVED)
            seed("Каша на проверке", FoodStatus.PENDING, FoodSource.USER)

            assertEquals(listOf("Каша на проверке", "Каша одобренная"), names("каша").sorted())
        }

    @Test
    fun hiddenFoodsCannotPushRealMatchesOutOfTheLimit() =
        runTest {
            seed("Аа каша скрытая 1", FoodStatus.HIDDEN)
            seed("Аб каша скрытая 2", FoodStatus.HIDDEN)
            seed("Вв каша", FoodStatus.APPROVED)

            assertEquals(
                listOf("Вв каша"),
                env.foods
                    .observeSearch("каша", limit = 2)
                    .first()
                    .map { it.name },
            )
        }

    @Test
    fun aBlankQueryOnTheAllTabSuggestsWhatWasEatenRecently() =
        runTest {
            val oats = food("Овсянка")
            food("Гречка")
            add(oats.id, 100.0)

            assertEquals(listOf("Овсянка"), names("  "))
        }

    @Test
    fun theRecentTabKeepsTheRecencyOrderAndFiltersByTheQuery() =
        runTest {
            val oats = food("Овсянка")
            val rice = food("Рис")
            add(oats.id, 100.0)
            env.clock.millis += 1_000
            add(rice.id, 100.0)

            assertEquals(listOf("Рис", "Овсянка"), names("", SearchTab.RECENT))
            assertEquals(listOf("Овсянка"), names("овс", SearchTab.RECENT))
        }

    @Test
    fun theFavoritesTabListsOnlyFavoritesAndTheRowsCarryTheFlag() =
        runTest {
            val oats = food("Овсянка")
            food("Рис")
            env.foods.toggleFavorite(oats.id)

            val favorites = search("", SearchTab.FAVORITES).first()
            assertEquals(listOf("Овсянка"), favorites.map { it.name })
            assertTrue(favorites.single().isFavorite)
            assertEquals(false, search("рис", SearchTab.ALL).first().single().isFavorite)
        }

    @Test
    fun anUnfavouritedFoodLeavesTheFavoritesTab() =
        runTest {
            val oats = food("Овсянка")
            env.foods.toggleFavorite(oats.id)
            env.foods.toggleFavorite(oats.id)

            assertEquals(emptyList(), names("", SearchTab.FAVORITES))
        }

    @Test
    fun recipesAppearOnTheirTabAndAfterFoodsOnTheAllTab() =
        runTest {
            val oats = food("Овсянка")
            env.recipes.save(
                Recipe(
                    "r1",
                    "Овсянка с ягодами",
                    300.0,
                    listOf(RecipeItem("ri1", "r1", oats.id, 100.0)),
                    1,
                    1,
                ),
            )

            assertEquals(listOf("Овсянка с ягодами"), names("", SearchTab.RECIPES))
            val all = search("овсянка", SearchTab.ALL).first()
            assertEquals(listOf("Овсянка", "Овсянка с ягодами"), all.map { it.name })
            assertEquals(ListedKind.RECIPE, all.last().kind)
            // 100 g of oats (370 kcal) cooked down to 300 g of dish.
            assertEquals(370.0 / 3, all.last().kcalPer100, 1e-9)
        }

    @Test
    fun aRecipeWhoseIngredientIsGoneIsLeftOutInsteadOfBreakingTheList() =
        runTest {
            env.recipes.save(Recipe("r1", "Сирота", 100.0, listOf(RecipeItem("ri1", "r1", "gone", 100.0)), 1, 1))

            assertEquals(emptyList(), names("", SearchTab.RECIPES))
        }

    @Test
    fun recipesDoNotShowUpInTheFoodOnlyTabs() =
        runTest {
            val oats = food("Овсянка")
            env.recipes.save(
                Recipe("r1", "Овсянка с ягодами", 300.0, listOf(RecipeItem("ri1", "r1", oats.id, 100.0)), 1, 1),
            )
            add(oats.id, 100.0)
            env.foods.toggleFavorite(oats.id)

            assertEquals(listOf("Овсянка"), names("", SearchTab.RECENT))
            assertEquals(listOf("Овсянка"), names("", SearchTab.FAVORITES))
        }

    @Test
    fun likeWildcardsInTheQueryAreLiteral() =
        runTest {
            food("Йогурт 100% натуральный")
            food("Йогурт греческий")

            assertEquals(listOf("Йогурт 100% натуральный"), names("100%"))
        }

    @Test
    fun theFavoritesQueryReturnsEveryFavoriteWithItsNutrients() =
        runTest {
            val oats = food("Овсянка")
            env.foods.toggleFavorite(oats.id)

            val favorites = env.foods.observeFavorites().first()

            assertEquals(listOf(oats.id), favorites.map { it.id })
            assertEquals(oats.per100, favorites.single().per100)
        }
}

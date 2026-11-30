@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.cash.turbine.test
import app.vyta.shared.catalog.CatalogError
import app.vyta.shared.catalog.CatalogFoodDto
import app.vyta.shared.catalog.CatalogResult
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.catalog.FakeCatalogApi
import app.vyta.shared.catalog.FoodSearchDto
import app.vyta.shared.catalog.RemoteFoodSearch
import app.vyta.shared.catalog.SqlDelightCatalogRepository
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.food.FoodOrigin
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.SearchTab
import app.vyta.shared.food.ToggleFavorite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun dto(id: String, name: String) =
    CatalogFoodDto(id, null, name, null, Nutrients(100.0, 5.0, 3.0, 15.0), "off", "approved", false, 1, 2)

/** Remote half of the search: local rows instantly, the catalog appended in its own section. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchCatalogTest : DbTest() {
    private val api = FakeCatalogApi()
    private val online = MutableStateFlow(true)

    @BeforeTest
    fun setMain() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): SearchViewModel {
        val catalog = SqlDelightCatalogRepository(env.database, env.clock, Dispatchers.Unconfined)
        val vm =
            SearchViewModel(
                SearchArgs(MealSlotKeys.DINNER),
                env.clock,
                ObserveFoodSearch(env.foods, env.recipes, env.computeRecipePer100),
                ToggleFavorite(env.foods),
                RemoteFoodSearch(api, catalog, env.clock, env.guard),
                online,
            )
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private suspend fun TestScope.type(vm: SearchViewModel, text: String) {
        vm.onEvent(SearchEvent.QueryChanged(text))
        advanceTimeBy(SearchViewModel.REMOTE_DEBOUNCE_MILLIS + 1)
        runCurrent()
    }

    private fun answer(vararg foods: CatalogFoodDto) {
        api.searchAnswer = { CatalogResult.Success(FoodSearchDto(foods.toList(), null)) }
    }

    @Test
    fun localRowsComeFirstAndTheCatalogSectionFollowsWithoutTheLocalDuplicates() =
        runTest {
            val mine = food("Каша овсяная")
            answer(dto(mine.id, "Каша овсяная"), dto("cat-1", "Каша манная"))
            val vm = viewModel()

            type(vm, "каша")

            val state = vm.state.value
            assertEquals(listOf("Каша овсяная"), (state.content as SearchContent.Results).items.map { it.name })
            val section = assertIs<CatalogSearchState.Results>(state.catalog)
            assertEquals(listOf("cat-1"), section.items.map { it.id }) // local wins on the same id
            assertTrue(section.items.single().isCatalog)
        }

    @Test
    fun nothingFoundIsSaidOnlyAfterTheCatalogHasAnswered() =
        runTest {
            val vm = viewModel()
            vm.onEvent(SearchEvent.QueryChanged("неведомое"))
            advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 1)
            runCurrent()
            assertEquals(SearchContent.Loading, vm.state.value.content) // catalog still pending

            answer()
            advanceTimeBy(SearchViewModel.REMOTE_DEBOUNCE_MILLIS + 1)
            runCurrent()
            assertEquals(SearchContent.Empty.NoMatches("неведомое"), vm.state.value.content)
        }

    @Test
    fun aShortQueryOrAnotherTabNeverAsksTheCatalog() =
        runTest {
            val vm = viewModel()
            type(vm, "к")
            assertEquals(CatalogSearchState.Idle, vm.state.value.catalog)
            type(vm, "каша")
            vm.onEvent(SearchEvent.TabSelected(SearchTab.FAVORITES))
            advanceTimeBy(SearchViewModel.REMOTE_DEBOUNCE_MILLIS + 1)
            runCurrent()
            assertEquals(CatalogSearchState.Idle, vm.state.value.catalog)
            assertTrue(api.searchCalls.size <= 1)
            assertEquals(false, api.searchCalls.contains("к"))
        }

    @Test
    fun offlineSearchesLocalFoodsOnlyAndShowsTheQuietHint() =
        runTest {
            food("Каша")
            online.value = false
            val vm = viewModel()
            type(vm, "каша")
            assertEquals(CatalogSearchState.Offline, vm.state.value.catalog)
            assertEquals(1, ((vm.state.value.content) as SearchContent.Results).items.size)
            assertTrue(api.searchCalls.isEmpty())
        }

    @Test
    fun aRateLimitPausesFurtherRequestsForTheRequestedTime() =
        runTest {
            api.searchAnswer = { CatalogResult.Failure(CatalogError.RateLimited(60)) }
            val vm = viewModel()
            type(vm, "каша")
            assertEquals(CatalogSearchState.Paused, vm.state.value.catalog)
            type(vm, "каша манная")
            assertEquals(CatalogSearchState.Paused, vm.state.value.catalog)
            assertEquals(1, api.searchCalls.size)
            env.clock.millis += 61_000
            answer(dto("cat-1", "Каша манная"))
            type(vm, "каша манная 2")
            assertIs<CatalogSearchState.Results>(vm.state.value.catalog)
            assertEquals(2, api.searchCalls.size)
        }

    @Test
    fun fastTypingAsksTheCatalogOnlyOnceForTheFinalText() =
        runTest {
            answer(dto("cat-1", "Каша манная"))
            val vm = viewModel()
            for (text in listOf("ка", "каш", "каша", "каша м")) {
                vm.onEvent(SearchEvent.QueryChanged(text))
                advanceTimeBy(100)
                runCurrent()
            }
            advanceTimeBy(SearchViewModel.REMOTE_DEBOUNCE_MILLIS + 1)
            runCurrent()

            assertEquals(listOf("каша м"), api.searchCalls)
        }

    @Test
    fun aPausedSearchTriesAgainByItselfWhenThePauseIsOver() =
        runTest {
            var calls = 0
            api.searchAnswer = {
                calls++
                if (calls == 1) {
                    CatalogResult.Failure(CatalogError.RateLimited(2))
                } else {
                    CatalogResult.Success(FoodSearchDto(listOf(dto("cat-1", "Каша манная")), null))
                }
            }
            val vm = viewModel()
            type(vm, "каша")
            assertEquals(CatalogSearchState.Paused, vm.state.value.catalog)

            env.clock.millis += 2_000
            advanceTimeBy(2_001)
            runCurrent()

            assertIs<CatalogSearchState.Results>(vm.state.value.catalog)
            assertEquals(2, calls)
        }

    @Test
    fun tappingACatalogRowCachesTheFoodBeforeOpeningIt() =
        runTest {
            answer(dto("cat-1", "Каша манная"))
            val vm = viewModel()
            type(vm, "каша")
            vm.effects.test {
                vm.onEvent(SearchEvent.OpenCatalogItem("cat-1"))
                runCurrent()
                assertEquals(SearchEffect.OpenFood("cat-1"), awaitItem())
            }
            val cached = assertNotNull(env.foods.get("cat-1"))
            assertEquals(FoodOrigin.CATALOG, cached.origin)
            assertTrue(env.outbox().isEmpty())
        }
}

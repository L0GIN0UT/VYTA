@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.SearchTab
import app.vyta.shared.food.ToggleFavorite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest : DbTest() {
    @BeforeTest
    fun setMain() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(slotKey: String? = MealSlotKeys.DINNER): SearchViewModel {
        val vm =
            SearchViewModel(
                SearchArgs(slotKey),
                env.clock,
                ObserveFoodSearch(env.foods, env.recipes, env.computeRecipePer100),
                ToggleFavorite(env.foods),
            )
        // WhileSubscribed: the state only moves while somebody collects it.
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun SearchViewModel.names(): List<String> =
        (state.value.content as? SearchContent.Results)?.items?.map { it.name }.orEmpty()

    private suspend fun TestScope.type(vm: SearchViewModel, text: String) {
        vm.onEvent(SearchEvent.QueryChanged(text))
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 1)
        runCurrent()
    }

    @Test
    fun aGivenSlotIsKeptAndWithoutOneTheTimeOfDayDecides() =
        runTest {
            assertEquals(MealSlotKeys.DINNER, viewModel(MealSlotKeys.DINNER).state.value.slotKey)
            // The test clock is at 12:00: lunch.
            assertEquals(MealSlotKeys.LUNCH, viewModel(slotKey = null).state.value.slotKey)
        }

    @Test
    fun anEmptySearchBoxSuggestsWhatWasEatenRecently() =
        runTest {
            add(food("Овсянка").id, 100.0)

            val vm = viewModel()

            val content = assertIs<SearchContent.Results>(vm.state.value.content)
            assertTrue(content.suggestsRecent)
            assertEquals(listOf("Овсянка"), vm.names())
        }

    @Test
    fun withNothingEatenYetTheEmptySearchBoxSaysSo() =
        runTest {
            val vm = viewModel()

            assertEquals(SearchContent.Empty.NothingYet(SearchTab.ALL), vm.state.value.content)
        }

    @Test
    fun theQueryIsShownAtOnceButTheSearchWaitsForTheTypingToPause() =
        runTest {
            food("Гречка")
            food("Рис")
            val vm = viewModel()

            vm.onEvent(SearchEvent.QueryChanged("греч"))
            advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS - 1)
            runCurrent()
            assertEquals("греч", vm.state.value.query)
            assertEquals(emptyList(), vm.names(), "still the old (empty) suggestions")

            advanceTimeBy(2)
            runCurrent()
            assertEquals(listOf("Гречка"), vm.names())
        }

    @Test
    fun onlyTheLastOfQuicklyTypedQueriesIsSearched() =
        runTest {
            food("Гречка")
            food("Рис")
            val vm = viewModel()

            vm.onEvent(SearchEvent.QueryChanged("р"))
            advanceTimeBy(100)
            vm.onEvent(SearchEvent.QueryChanged("гр"))
            advanceTimeBy(100)
            vm.onEvent(SearchEvent.QueryChanged("гре"))
            advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 1)
            runCurrent()

            assertEquals(listOf("Гречка"), vm.names())
        }

    @Test
    fun yoAndYeMatchInTheQuery() =
        runTest {
            food("Зелёный горошек")
            val vm = viewModel()

            type(vm, "зеленый")

            assertEquals(listOf("Зелёный горошек"), vm.names())
        }

    @Test
    fun surroundingSpacesAreNotSearchedButStayInTheBox() =
        runTest {
            food("Гречка")
            val vm = viewModel()

            type(vm, "  греч ")

            assertEquals("  греч ", vm.state.value.query)
            assertEquals(listOf("Гречка"), vm.names())
        }

    @Test
    fun noMatchesLeavesOnlyTheManualEntryWithTheQuery() =
        runTest {
            food("Гречка")
            val vm = viewModel()

            type(vm, "пудинг чиа")

            assertEquals(SearchContent.Empty.NoMatches("пудинг чиа"), vm.state.value.content)
        }

    @Test
    fun switchingTheTabIsImmediateAndKeepsTheQuery() =
        runTest {
            val oats = food("Овсянка")
            food("Овсяное печенье")
            env.foods.toggleFavorite(oats.id)
            val vm = viewModel()
            type(vm, "овс")
            assertEquals(2, vm.names().size)

            vm.onEvent(SearchEvent.TabSelected(SearchTab.FAVORITES))
            runCurrent()

            assertEquals(SearchTab.FAVORITES, vm.state.value.tab)
            assertEquals("овс", vm.state.value.query)
            assertEquals(listOf("Овсянка"), vm.names())
        }

    @Test
    fun anEmptyTabNamesItsOwnReasonEvenWithAQueryTyped() =
        runTest {
            food("Овсянка")
            val vm = viewModel()

            vm.onEvent(SearchEvent.TabSelected(SearchTab.FAVORITES))
            runCurrent()
            assertEquals(SearchContent.Empty.NothingYet(SearchTab.FAVORITES), vm.state.value.content)

            type(vm, "овс")
            assertEquals(SearchContent.Empty.NoMatches("овс"), vm.state.value.content)
        }

    @Test
    fun clearingTheQueryReturnsToTheSuggestionsWithoutWaiting() =
        runTest {
            add(food("Овсянка").id, 100.0)
            food("Рис")
            val vm = viewModel()
            type(vm, "рис")
            assertEquals(listOf("Рис"), vm.names())

            vm.onEvent(SearchEvent.ClearQuery)
            runCurrent()

            assertEquals("", vm.state.value.query)
            assertEquals(listOf("Овсянка"), vm.names())
        }

    @Test
    fun favoritingARowFlipsItsFlagAndUnfavoritingDropsItFromTheTab() =
        runTest {
            val oats = food("Овсянка")
            val vm = viewModel()
            type(vm, "овс")

            vm.onEvent(SearchEvent.ToggleFavorite(oats.id))
            runCurrent()
            assertTrue((vm.state.value.content as SearchContent.Results).items.single().isFavorite)

            vm.onEvent(SearchEvent.TabSelected(SearchTab.FAVORITES))
            runCurrent()
            assertEquals(listOf("Овсянка"), vm.names())

            vm.onEvent(SearchEvent.ToggleFavorite(oats.id))
            runCurrent()
            assertEquals(SearchContent.Empty.NoMatches("овс"), vm.state.value.content)
        }

    @Test
    fun aVeryLongQueryIsCutToTheNameLimit() =
        runTest {
            val vm = viewModel()

            vm.onEvent(SearchEvent.QueryChanged("я".repeat(500)))
            runCurrent()

            assertEquals(200, vm.state.value.query.length)
        }
}

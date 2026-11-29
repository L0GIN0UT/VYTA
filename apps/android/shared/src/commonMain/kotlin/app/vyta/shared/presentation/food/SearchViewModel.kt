package app.vyta.shared.presentation.food

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.Limits
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.SearchTab
import app.vyta.shared.food.ToggleFavorite
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Navigation argument of the search screen; [slotKey] is null when it was opened without a meal in mind. */
data class SearchArgs(
    val slotKey: String?,
)

sealed interface SearchContent {
    data object Loading : SearchContent

    /** [suggestsRecent]: no query typed, the rows are what was eaten lately (the box is empty but not useless). */
    data class Results(
        val items: List<FoodListItem>,
        val suggestsRecent: Boolean,
    ) : SearchContent

    sealed interface Empty : SearchContent {
        /** A query was searched and nothing matched: the screen offers manual entry, prefilled with [query]. */
        data class NoMatches(
            val query: String,
        ) : Empty

        /** Nothing to list on [tab] yet (nothing eaten, no favorites, no recipes). */
        data class NothingYet(
            val tab: SearchTab,
        ) : Empty
    }
}

/** [query] is what the box shows (as typed); the list follows it after a short pause in typing. */
data class SearchUiState(
    val query: String,
    val tab: SearchTab,
    /** The meal the user is adding to: the one from the route, or the one that fits the time of day. */
    val slotKey: String,
    val content: SearchContent,
)

sealed interface SearchEvent {
    data class QueryChanged(
        val text: String,
    ) : SearchEvent

    data object ClearQuery : SearchEvent

    data class TabSelected(
        val tab: SearchTab,
    ) : SearchEvent

    data class ToggleFavorite(
        val foodId: String,
    ) : SearchEvent
}

class SearchViewModel(
    args: SearchArgs,
    clock: AppClock,
    observeSearch: ObserveFoodSearch,
    private val toggleFavorite: ToggleFavorite,
) : ViewModel() {
    private val slotKey = args.slotKey ?: DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay())
    private val queryFlow = MutableStateFlow("")
    private val tab = MutableStateFlow(SearchTab.ALL)

    /** What the search box shows: straight from the source, so typing is never rendered from a stale copy. */
    val query: StateFlow<String> = queryFlow.asStateFlow()

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private val content =
        combine(
            // A cleared box goes back to the suggestions at once; typing waits for a pause.
            queryFlow.map { it.trim() }.debounce { if (it.isEmpty()) 0L else DEBOUNCE_MILLIS }.distinctUntilChanged(),
            tab,
        ) { text, selected -> text to selected }
            .flatMapLatest { (text, selected) ->
                observeSearch(text, selected).map { items -> contentOf(text, selected, items) }
            }

    val state: StateFlow<SearchUiState> =
        combine(queryFlow, tab, content) { text, selected, rows -> SearchUiState(text, selected, slotKey, rows) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                SearchUiState("", SearchTab.ALL, slotKey, SearchContent.Loading),
            )

    fun onEvent(event: SearchEvent) {
        when (event) {
            is SearchEvent.QueryChanged -> {
                queryFlow.value =
                    event.text.withoutLineBreaks().takeCodePoints(Limits.MAX_NAME_LENGTH)
            }

            SearchEvent.ClearQuery -> {
                queryFlow.value = ""
            }

            is SearchEvent.TabSelected -> {
                tab.value = event.tab
            }

            // A food that vanished meanwhile is NotFound: the list refreshes by itself, so there is nothing to tell.
            is SearchEvent.ToggleFavorite -> {
                viewModelScope.launch { toggleFavorite(event.foodId) }
            }
        }
    }

    private fun contentOf(
        text: String,
        selected: SearchTab,
        items: List<FoodListItem>,
    ): SearchContent =
        when {
            items.isNotEmpty() -> {
                SearchContent.Results(
                    items,
                    suggestsRecent =
                        text.isEmpty() && selected == SearchTab.ALL,
                )
            }

            text.isNotEmpty() -> {
                SearchContent.Empty.NoMatches(text)
            }

            else -> {
                SearchContent.Empty.NothingYet(selected)
            }
        }

    companion object {
        /** Pause in typing after which the list is refreshed. */
        const val DEBOUNCE_MILLIS = 250L
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

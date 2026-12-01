package app.vyta.shared.presentation.food

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.catalog.RemoteFoodSearch
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.common.today
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.LastPortion
import app.vyta.shared.diary.NextMealSlot
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.ObserveLastPortions
import app.vyta.shared.diary.occupiedSlotKeys
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.Limits
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.SearchTab
import app.vyta.shared.food.ToggleFavorite
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/**
 * Navigation argument of the search screen; [slotKey] is null when it was opened without a meal in mind (the next
 * empty meal by time is then offered), [date] null means today.
 */
data class SearchArgs(
    val slotKey: String?,
    val date: LocalDate? = null,
)

/** What the search needs to log a food without opening its card; without it the search only finds. */
class SearchLogging(
    val slots: ObserveLoggableSlots,
    val day: ObserveDay,
    val lastPortions: ObserveLastPortions,
    val addEntry: AddDiaryEntry,
    val deleteEntry: DeleteDiaryEntry,
)

/** One meal of the "Куда записываем" sheet. */
data class SearchSlot(
    val key: String,
    val name: String,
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
    /** The shared-catalog section under the local rows; [CatalogSearchState.Idle] when the catalog is not asked. */
    val catalog: CatalogSearchState = CatalogSearchState.Idle,
    /** The day the food is logged into ("Обед · сегодня"). */
    val date: LocalDate,
    val today: LocalDate,
    /** The meals of the context sheet, in the user's order. */
    val slots: List<SearchSlot> = emptyList(),
    /** What was eaten last, by food id: the recent rows show it and the "+" repeats it. */
    val lastPortions: Map<String, LastPortion> = emptyMap(),
    /**
     * False until the meal was settled from what the day holds: until then [slotKey] is only the time-of-day guess
     * and the screen does not print it, so the chip never flickers from one meal to another.
     */
    val contextReady: Boolean = true,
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

    /** The "Куда записываем" sheet: a meal and/or a day was picked (null keeps the current one). */
    data class ContextChanged(
        val slotKey: String? = null,
        val date: LocalDate? = null,
    ) : SearchEvent

    /** The "+" of a recent row: logs the last portion of [foodId] into the current meal and day at once. */
    data class QuickAdd(
        val foodId: String,
    ) : SearchEvent

    /** "Отменить" of the snackbar after [QuickAdd]. */
    data class UndoLogged(
        val entryId: String,
    ) : SearchEvent

    /** A row of the catalog section was tapped: the food is cached first, then [SearchEffect.OpenFood] follows. */
    data class OpenCatalogItem(
        val foodId: String,
    ) : SearchEvent
}

sealed interface SearchEffect {
    /** A quick add went through; the screen says so and offers to take it back. */
    data class Logged(
        val entryId: String,
        val slotKey: String,
        val date: LocalDate,
        val kcal: Int,
        val dayClosed: Boolean,
    ) : SearchEffect

    data object LogFailed : SearchEffect

    /** "Отменить" after a quick add did not go through: the entry is still in the diary. */
    data object UndoFailed : SearchEffect

    data class OpenFood(
        val foodId: String,
    ) : SearchEffect
}

@Suppress("LongParameterList") // constructor-injected collaborators of one screen
class SearchViewModel(
    args: SearchArgs,
    private val clock: AppClock,
    observeSearch: ObserveFoodSearch,
    private val toggleFavorite: ToggleFavorite,
    /** Null leaves the search local-only. */
    private val remote: RemoteFoodSearch? = null,
    /** Network state; the catalog is not asked while offline (the screen says so quietly). */
    online: Flow<Boolean> = flowOf(true),
    private val logging: SearchLogging? = null,
) : ViewModel() {
    private val chosenSlot = MutableStateFlow(args.slotKey)
    private val chosenDate = MutableStateFlow(args.date ?: clock.today())
    private val queryFlow = MutableStateFlow("")
    private val tab = MutableStateFlow(SearchTab.ALL)
    private val quickAdding = mutableSetOf<String>()

    /** What the search box shows: straight from the source, so typing is never rendered from a stale copy. */
    val query: StateFlow<String> = queryFlow.asStateFlow()

    private val effectChannel = Channel<SearchEffect>(Channel.BUFFERED)
    val effects: Flow<SearchEffect> = effectChannel.receiveAsFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val catalog: Flow<CatalogSearchState> =
        combine(
            queryFlow.map { it.trim() }.distinctUntilChanged(),
            tab,
            online.distinctUntilChanged(),
        ) { text, selected, on -> Triple(text, selected, on) }
            .flatMapLatest { (text, selected, on) ->
                when {
                    remote == null || selected != SearchTab.ALL || !RemoteFoodSearch.isValidQuery(text) -> {
                        flowOf(CatalogSearchState.Idle)
                    }

                    !on -> {
                        flowOf(CatalogSearchState.Offline)
                    }

                    else -> {
                        flow {
                            emit(CatalogSearchState.Loading)
                            delay(REMOTE_DEBOUNCE_MILLIS)
                            emitAll(remote.search(text))
                        }
                    }
                }
            }

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private val local =
        combine(
            // A cleared box goes back to the suggestions at once; typing waits for a pause.
            queryFlow.map { it.trim() }.debounce { if (it.isEmpty()) 0L else DEBOUNCE_MILLIS }.distinctUntilChanged(),
            tab,
        ) { text, selected -> text to selected }
            .flatMapLatest { (text, selected) ->
                observeSearch(text, selected).map { items -> Triple(text, selected, items) }
            }

    /** Meal, day and the meals of the sheet, settled together so the screen never shows a meal of another day. */
    private data class Context(
        val slotKey: String,
        val date: LocalDate,
        val slots: List<SearchSlot>,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val context: Flow<Context> =
        chosenDate.flatMapLatest { date ->
            val slots = logging?.slots?.invoke() ?: flowOf(emptyList())
            val filled = logging?.day?.invoke(date)?.map { it.occupiedSlotKeys() } ?: flowOf(emptySet())
            combine(chosenSlot, slots, filled) { chosen, loggable, filledKeys ->
                val minute = clock.minuteOfDay()
                // An explicit meal wins; otherwise the next empty one by time (the plain time of day without slots).
                val key = chosen ?: NextMealSlot.suggest(loggable, filledKeys, minute)
                Context(key, date, loggable.map { SearchSlot(it.key, it.name) })
            }
        }

    private val lastPortions: Flow<Map<String, LastPortion>> =
        logging?.lastPortions?.invoke() ?: flowOf(emptyMap())

    val state: StateFlow<SearchUiState> =
        combine(
            combine(queryFlow, tab, local, catalog) { typed, selected, (text, shown, items), remoteState ->
                val section = remoteState.withoutLocal(items)
                SearchUiState(
                    query = typed,
                    tab = selected,
                    slotKey = "",
                    content = contentOf(text, shown, items, section),
                    catalog = section,
                    date = clock.today(),
                    today = clock.today(),
                )
            },
            context,
            lastPortions,
        ) { base, ctx, portions ->
            base.copy(
                slotKey = ctx.slotKey,
                date = ctx.date,
                slots = ctx.slots,
                lastPortions = portions,
                contextReady = true,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            SearchUiState(
                query = "",
                tab = SearchTab.ALL,
                slotKey = args.slotKey ?: DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay()),
                content = SearchContent.Loading,
                date = args.date ?: clock.today(),
                today = clock.today(),
                contextReady = args.slotKey != null,
            ),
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

            is SearchEvent.ContextChanged -> {
                event.slotKey?.let { chosenSlot.value = it }
                event.date?.let { chosenDate.value = it }
            }

            is SearchEvent.QuickAdd -> {
                quickAdd(event.foodId)
            }

            is SearchEvent.UndoLogged -> {
                undoLogged(event.entryId)
            }

            is SearchEvent.OpenCatalogItem -> {
                viewModelScope.launch {
                    // An id of an older result list opens nothing; the list refreshes by itself.
                    remote?.open(event.foodId)?.let { effectChannel.send(SearchEffect.OpenFood(it.id)) }
                }
            }
        }
    }

    private fun undoLogged(entryId: String) {
        val log = logging ?: return
        viewModelScope.launch {
            if (log.deleteEntry(entryId) is DomainResult.Failure) effectChannel.send(SearchEffect.UndoFailed)
        }
    }

    private fun quickAdd(foodId: String) {
        val log = logging ?: return
        val shown = state.value
        val last = shown.lastPortions[foodId] ?: return
        // Added before launching, on the calling thread: a second tap on the same "+" sees the flag even before the
        // first add has run, so one food is never logged twice by a double tap.
        if (!quickAdding.add(foodId)) return
        viewModelScope.launch {
            try {
                val request = AddEntryRequest(shown.date, shown.slotKey, EntryTarget.OfFood(foodId), last.portion)
                val effect =
                    when (val result = log.addEntry(request)) {
                        is DomainResult.Failure -> {
                            SearchEffect.LogFailed
                        }

                        is DomainResult.Success -> {
                            SearchEffect.Logged(
                                entryId = result.value.id,
                                slotKey = shown.slotKey,
                                date = shown.date,
                                kcal = (result.value.snapshot?.kcal ?: 0.0).roundToInt(),
                                dayClosed = log.addEntry.isDayClosed(shown.date),
                            )
                        }
                    }
                effectChannel.send(effect)
            } finally {
                // Whatever happened, the next tap on this "+" must work again.
                quickAdding.remove(foodId)
            }
        }
    }

    private fun CatalogSearchState.withoutLocal(items: List<FoodListItem>): CatalogSearchState {
        if (this !is CatalogSearchState.Results) return this
        val known = items.mapTo(mutableSetOf()) { it.id }
        return CatalogSearchState.Results(this.items.filter { it.id !in known })
    }

    private fun contentOf(
        text: String,
        selected: SearchTab,
        items: List<FoodListItem>,
        catalog: CatalogSearchState,
    ): SearchContent =
        when {
            items.isNotEmpty() -> {
                SearchContent.Results(
                    items,
                    suggestsRecent =
                        text.isEmpty() && selected == SearchTab.ALL,
                )
            }

            catalog is CatalogSearchState.Results && catalog.items.isNotEmpty() -> {
                SearchContent.Results(emptyList(), suggestsRecent = false)
            }

            // "Nothing found" only once the catalog is done, failed or skipped.
            catalog is CatalogSearchState.Loading -> {
                SearchContent.Loading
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

        /** Pause in typing before the catalog is asked (it is a network request). */
        const val REMOTE_DEBOUNCE_MILLIS = 400L
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

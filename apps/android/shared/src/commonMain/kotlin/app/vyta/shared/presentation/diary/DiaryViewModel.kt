package app.vyta.shared.presentation.diary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.diary.AddWater
import app.vyta.shared.diary.CopyDiaryEntries
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.ObserveDiaryDay
import app.vyta.shared.diary.RemoveWater
import app.vyta.shared.diary.SetDayCompleted
import app.vyta.shared.goals.todayFlow
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.sync.ObserveSyncStatus
import app.vyta.shared.sync.RetryUnsynced
import app.vyta.shared.sync.SyncStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.roundToInt

private const val STOP_TIMEOUT_MILLIS = 5_000L
private const val WATER_STEP_ML = 250

/**
 * A change that is waiting for its sync run for less than this is not worth a strip: every edit enqueues an op and
 * the sync trigger sends it within seconds, so showing "Не отправлено" at once would flicker on every tap.
 */
const val UNSENT_BANNER_DELAY_MILLIS = 5_000L

/** The date the user chose; null means "follow today", so the screen moves on by itself at midnight. */
private data class Selection(
    val fixed: LocalDate?,
)

/** Collaborators of [DiaryViewModel] that act on the diary (grouped to keep the constructor readable). */
class DiaryActions(
    val addWater: AddWater,
    val removeWater: RemoveWater,
    val copy: CopyDiaryEntries,
    val delete: DeleteDiaryEntry,
    val undoMeal: UndoMealEdit,
    val setCompleted: SetDayCompleted,
)

/** Collaborators of [DiaryViewModel] for the sync strip. */
class DiarySync(
    val status: ObserveSyncStatus,
    val retry: RetryUnsynced,
    /** Asks for a sync run now (without waiting for its result); a lambda so the engine stays out of this class. */
    val sendNow: () -> Unit,
)

@Suppress("LongParameterList", "TooManyFunctions") // collaborators of one screen; one handler per user action
class DiaryViewModel(
    private val observeDay: ObserveDiaryDay,
    private val actions: DiaryActions,
    private val sync: DiarySync,
    private val messages: UserMessages,
    private val clock: AppClock,
    settings: SettingsStore,
    handoff: DiaryHandoff,
) : ViewModel() {
    private val selection = MutableStateFlow(Selection(null))
    private val effectChannel = Channel<DiaryEffect>(Channel.BUFFERED)

    /** Slots with a "repeat yesterday" in flight: a second tap must not copy the meal twice. */
    private val repeating = mutableSetOf<String>()

    /** Undos already acted on: a second tap on the same "Отменить" must not undo twice (a restore would duplicate). */
    private val consumedUndos = mutableSetOf<DiaryUndo>()

    val effects: Flow<DiaryEffect> =
        merge(
            effectChannel.receiveAsFlow(),
            handoff.undos
                .filter { clock.nowMillis() - it.offeredAtMillis <= DiaryHandoff.UNDO_WINDOW_MILLIS }
                .map { DiaryEffect.Undoable(DiaryUndo.FromEditor(it.undo)) },
        ).onEach { effect ->
            // An undo that is offered again (an equal move, say) is a new chance to undo.
            if (effect is DiaryEffect.Undoable) consumedUndos.remove(effect.undo)
        }

    val state: StateFlow<DiaryUiState> =
        combine(
            days(),
            // Starts with "nothing known yet" so the day is not held back by a strip that is still waiting.
            sync
                .status()
                .map(::bannerOf)
                .bannerAfterDelay()
                .map { it to true }
                .onStart { emit(DiarySyncBanner.None to false) },
            settings.settings.map { it.alwaysShowDetailedNutrients },
        ) { shown, (banner, syncKnown), details ->
            shown.copy(banner = banner, syncKnown = syncKnown, showDetails = details)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            DiaryUiState.initial(clock.today()),
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun days(): Flow<DiaryUiState> =
        combine(todayFlow(clock), selection) { today, chosen -> today to (chosen.fixed ?: today) }
            .flatMapLatest { (today, date) ->
                // The state is built from the loaded day, so the date and its content never disagree.
                observeDay(date, today).map { DiaryUiState(date, today, it) }
            }

    /** Failed and Offline are shown as soon as they are known; "unsent" only once it has lasted. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Flow<DiarySyncBanner>.bannerAfterDelay(): Flow<DiarySyncBanner> =
        transformLatest { banner ->
            if (banner is DiarySyncBanner.Unsent) delay(UNSENT_BANNER_DELAY_MILLIS)
            emit(banner)
        }

    fun onEvent(event: DiaryEvent) {
        when (event) {
            DiaryEvent.PreviousDay -> go(shownDate().minus(1, DateTimeUnit.DAY))
            DiaryEvent.NextDay -> go(shownDate().plusDays(1))
            DiaryEvent.GoToToday -> selection.value = Selection(null)
            is DiaryEvent.PickDate -> go(event.date)
            DiaryEvent.AddWater -> addWater()
            is DiaryEvent.RepeatYesterday -> repeatYesterday(event.slotKey)
            DiaryEvent.CloseDay -> setCompleted(true)
            DiaryEvent.ReopenDay -> setCompleted(false)
            is DiaryEvent.CopyDay -> copyDay(event.target)
            DiaryEvent.SendNow -> sendNow()
            DiaryEvent.RetryFailed -> retryFailed()
            is DiaryEvent.Undo -> undo(event.undo)
        }
    }

    /** The day on screen (what the user sees and acts on), not a fresh read of the clock. */
    private fun shownDate(): LocalDate = selection.value.fixed ?: state.value.today

    private fun go(date: LocalDate) {
        val today = state.value.today
        val limited = minOf(date, today.plusDays(DiaryUiState.MAX_DAYS_AHEAD))
        selection.value = Selection(if (limited == today) null else limited)
    }

    private fun addWater() {
        val date = shownDate()
        viewModelScope.launch {
            val effect =
                when (val result = actions.addWater(date, WATER_STEP_ML)) {
                    is DomainResult.Success -> DiaryEffect.Undoable(DiaryUndo.Water(result.value.id, WATER_STEP_ML))
                    is DomainResult.Failure -> DiaryEffect.Failed(DiaryFailure.WATER)
                }
            effectChannel.send(effect)
        }
    }

    private fun setCompleted(completed: Boolean) {
        val date = shownDate()
        viewModelScope.launch {
            if (actions.setCompleted(date, completed) is DomainResult.Failure) {
                effectChannel.send(DiaryEffect.Failed(DiaryFailure.COMPLETE))
            }
        }
    }

    private fun copyDay(target: LocalDate) {
        val source = shownDate()
        viewModelScope.launch {
            val effect =
                when (val result = actions.copy.copyDay(source, target)) {
                    is DomainResult.Failure -> {
                        DiaryEffect.Failed(DiaryFailure.COPY_DAY)
                    }

                    is DomainResult.Success -> {
                        val copies = result.value
                        val kcal = copies.sumOf { it.snapshot?.kcal ?: 0.0 }.roundToInt()
                        if (copies.isEmpty()) {
                            DiaryEffect.NothingToRepeat
                        } else {
                            DiaryEffect.Undoable(DiaryUndo.DayCopied(target, kcal, copies.map { it.id }))
                        }
                    }
                }
            effectChannel.send(effect)
        }
    }

    private fun repeatYesterday(slotKey: String) {
        // Added before launching, on the calling thread: two taps in a row see the flag even before the first runs.
        if (!repeating.add(slotKey)) return
        val date = shownDate()
        viewModelScope.launch {
            try {
                effectChannel.send(repeatEffect(date, slotKey))
            } finally {
                repeating.remove(slotKey)
            }
        }
    }

    private suspend fun repeatEffect(date: LocalDate, slotKey: String): DiaryEffect =
        when (val result = actions.copy.repeatYesterdayMeal(date, slotKey)) {
            is DomainResult.Failure -> {
                DiaryEffect.Failed(DiaryFailure.REPEAT)
            }

            is DomainResult.Success -> {
                val copies = result.value
                if (copies.isEmpty()) {
                    DiaryEffect.NothingToRepeat
                } else {
                    val kcal = copies.sumOf { it.snapshot?.kcal ?: 0.0 }.roundToInt()
                    DiaryEffect.Undoable(DiaryUndo.Repeated(slotKey, kcal, copies.map { it.id }))
                }
            }
        }

    private fun undo(undo: DiaryUndo) {
        if (!consumedUndos.add(undo)) return
        viewModelScope.launch {
            val failed =
                when (undo) {
                    is DiaryUndo.Water -> actions.removeWater(undo.entryId) is DomainResult.Failure
                    is DiaryUndo.Repeated -> undo.entryIds.map { actions.delete(it) }.any { it is DomainResult.Failure }
                    is DiaryUndo.DayCopied -> undo.entryIds.map { actions.delete(it) }.any { it is DomainResult.Failure }
                    is DiaryUndo.FromEditor -> !actions.undoMeal(undo.undo)
                }
            if (failed) effectChannel.send(DiaryEffect.Failed(DiaryFailure.UNDO))
        }
    }

    private fun sendNow() {
        sync.sendNow()
        messages.post(UserMessage.SendStarted)
    }

    private fun retryFailed() {
        viewModelScope.launch {
            sync.retry()
            messages.post(UserMessage.SyncRetried)
        }
    }

    /** Failed first: refused changes need the user even while the network is down; then offline; then unsent. */
    private fun bannerOf(status: SyncStatus): DiarySyncBanner =
        when {
            status.dead > 0 -> DiarySyncBanner.Failed(status.dead)
            !status.online -> DiarySyncBanner.Offline
            status.pending > 0 -> DiarySyncBanner.Unsent(status.pending)
            else -> DiarySyncBanner.None
        }
}

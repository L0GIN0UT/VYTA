package app.vyta.shared.presentation.diary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.diary.DetailSums
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MacroSums
import app.vyta.shared.diary.MealView
import app.vyta.shared.diary.ObserveDiaryDay
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.PortionStepper
import app.vyta.shared.diary.RemoveDiaryEntry
import app.vyta.shared.diary.UpdateDiaryEntry
import app.vyta.shared.format.DayProgress
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

private const val STOP_TIMEOUT_MILLIS = 5_000L

/** Pause after the last tap on a stepper before the portion is written: ten taps are one write, not ten. */
const val PORTION_SETTLE_MILLIS = 400L

/** Collaborators of [MealEditViewModel] that change entries. */
class MealEditActions(
    val update: UpdateDiaryEntry,
    val remove: RemoveDiaryEntry,
    val undoMeal: UndoMealEdit,
)

/**
 * A portion the user changed. [committedFrom] is null while it still has to be written (the row is "dirty"); once
 * written it holds the stored grams from before the write: the change keeps being displayed until the stored value
 * moves away from that (our own write arriving, or somebody else's update), so the row never flickers back and a
 * later external update is never hidden by a stale value.
 */
private data class Pending(
    val quantity: ItemQuantity,
    val committedFrom: Double? = null,
    /** The stored grams this change was made on top of; if the store has moved on by write time it is stale. */
    val basedOn: Double? = null,
) {
    val isDirty: Boolean get() = committedFrom == null
}

/** Local, not yet stored parts of the screen state. */
private data class LocalUi(
    val pending: Map<String, Pending>,
    val moving: String?,
    /** Typed values outside the allowed range, by entry id: shown as typed, never saved. */
    val invalid: Map<String, Double>,
)

/**
 * Editor of one meal of one day. A tap on a stepper changes what is shown at once (items, header sums) and is
 * written [PORTION_SETTLE_MILLIS] after the last tap of that row. Leaving the screen any way saves what is still
 * dirty: [MealEditEvent.Done] waits for it, and [onCleared] hands the rest to [appScope], which outlives the screen.
 * An undo that is still on offer when the editor closes goes to the diary through [handoff].
 */
@Suppress("LongParameterList", "TooManyFunctions") // collaborators of one screen; one handler per user action
class MealEditViewModel(
    private val date: LocalDate,
    private val slotKey: String,
    observeDay: ObserveDiaryDay,
    private val actions: MealEditActions,
    private val clock: AppClock,
    private val appScope: CoroutineScope,
    settings: SettingsStore,
    private val handoff: DiaryHandoff,
) : ViewModel() {
    private val pending = MutableStateFlow<Map<String, Pending>>(emptyMap())
    private val moving = MutableStateFlow<String?>(null)
    private val invalid = MutableStateFlow<Map<String, Double>>(emptyMap())
    private val commitJobs = mutableMapOf<String, Job>()
    private var closing = false
    private var lastUndo: Pair<MealUndo, Long>? = null
    private val effectChannel = Channel<MealEditEffect>(Channel.BUFFERED)
    private val closeChannel = Channel<Unit>(Channel.BUFFERED)

    val effects: Flow<MealEditEffect> = effectChannel.receiveAsFlow()

    /** Fires once everything is saved after [MealEditEvent.Done]: the screen then leaves. */
    val closeRequests: Flow<Unit> = closeChannel.receiveAsFlow()

    /** The stored day, collected from the start so a tap always steps from the latest stored value. */
    private val day: StateFlow<DiaryDayView?> =
        observeDay(date, clock.today()).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val deleting = mutableSetOf<String>()
    private val consumedUndos = mutableSetOf<MealUndo>()

    init {
        // A written portion stops being remembered once the store has moved on from what it was before the write
        // (our write arriving, or somebody else's update): from then on the stored value is the truth.
        viewModelScope.launch {
            day.filterNotNull().collect { view ->
                val stored = meal(view)?.items.orEmpty().associate { it.entryId to it.quantity.grams }
                pending.update { map -> map.filter { (id, edit) -> edit.isDirty || stored[id] == edit.committedFrom } }
            }
        }
    }

    private fun meal(view: DiaryDayView?): MealView? = view?.meals?.firstOrNull { it.slotKey == slotKey }

    private fun storedItems(): Map<String, DiaryItem> = meal(day.value)?.items.orEmpty().associateBy { it.entryId }

    val state: StateFlow<MealEditUiState> =
        combine(
            day.filterNotNull(),
            combine(pending, moving, invalid, ::LocalUi),
            settings.settings.map { it.alwaysShowDetailedNutrients },
        ) { view, local, showDetails -> build(view, local, showDetails) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                MealEditUiState(date, slotKey),
            )

    private fun build(
        view: DiaryDayView,
        local: LocalUi,
        showDetails: Boolean,
    ): MealEditUiState {
        val meal = meal(view)
        val items = meal?.items.orEmpty().map { it.withPending(local.pending) }
        val sums = MacroSums.of(items)
        // The day's remaining follows what is shown here, before anything is saved.
        val dayKcal = (view.eaten.kcal - (meal?.sums?.kcal ?: 0.0) + sums.kcal).roundToInt()
        return MealEditUiState(
            date = date,
            slotKey = slotKey,
            loaded = true,
            slotName = meal?.slotName,
            items = items.map { editItem(it, local.invalid[it.entryId]) },
            sums = sums,
            details = DetailSums.of(items),
            showDetails = showDetails,
            firstMinute = meal?.firstMinute,
            moveTargets = view.meals.filter { it.slotKey != slotKey }.map(::slotChoice),
            movingEntryId = local.moving?.takeIf { id -> items.any { it.entryId == id } },
            today = clock.today(),
            remainingKcal = view.plan?.let { DayProgress.of(it.kcal, dayKcal, 0).remainingKcal },
            dayKcal = dayKcal,
        )
    }

    private fun slotChoice(meal: MealView) =
        SlotChoice(meal.slotKey, meal.slotName, kcal = meal.kcal, isEmpty = meal.items.isEmpty())

    private fun DiaryItem.withPending(edits: Map<String, Pending>): DiaryItem {
        val edit = edits[entryId] ?: return this
        val shown = edit.isDirty || edit.committedFrom == quantity.grams
        return if (shown && edit.quantity.grams != quantity.grams) withQuantity(edit.quantity) else this
    }

    private fun editItem(item: DiaryItem, invalidValue: Double?): MealEditItem {
        val range = PortionStepper.range(item.quantity)
        return MealEditItem(
            item = item,
            canDecrement = PortionStepper.step(item.quantity, up = false) != null,
            canIncrement = PortionStepper.step(item.quantity, up = true) != null,
            minValue = range.start,
            maxValue = range.endInclusive,
            invalidValue = invalidValue,
        )
    }

    fun onEvent(event: MealEditEvent) {
        when (event) {
            is MealEditEvent.Step -> step(event.entryId, event.up)
            is MealEditEvent.SetValue -> typed(event.entryId, event.value)
            is MealEditEvent.Delete -> delete(event.entryId)
            is MealEditEvent.OpenMove -> moving.value = event.entryId
            MealEditEvent.DismissMove -> moving.value = null
            is MealEditEvent.MoveTo -> moveTo(event.slotKey)
            is MealEditEvent.Undo -> undo(event.undo)
            MealEditEvent.Done -> done()
        }
    }

    /** What the row shows now: the stored item with its pending portion applied. */
    private fun shownItem(entryId: String): DiaryItem? = storedItems()[entryId]?.withPending(pending.value)

    private fun step(entryId: String, up: Boolean) {
        invalid.update { it - entryId }
        change(entryId) { PortionStepper.step(it, up) }
    }

    private fun typed(entryId: String, value: Double) {
        val current = shownItem(entryId)?.quantity ?: return
        if (PortionStepper.isOutOfRange(current, value)) {
            // Kept as typed so the user sees and corrects it; the stored portion stays what it was.
            invalid.update { it + (entryId to value) }
            return
        }
        invalid.update { it - entryId }
        change(entryId) { PortionStepper.typed(it, value) }
    }

    private fun change(entryId: String, next: (ItemQuantity) -> ItemQuantity?) {
        val current = shownItem(entryId)?.quantity ?: return
        val changed = next(current) ?: return
        val basedOn = pending.value[entryId]?.takeIf { it.isDirty }?.basedOn ?: storedItems()[entryId]?.quantity?.grams
        pending.update { it + (entryId to Pending(changed, basedOn = basedOn)) }
        commitJobs[entryId]?.cancel()
        commitJobs[entryId] =
            viewModelScope.launch {
                delay(PORTION_SETTLE_MILLIS)
                commit(entryId)
            }
    }

    /** Writes the dirty portion of one row. A failure drops it so the row shows what is really stored. */
    private suspend fun commit(entryId: String) {
        val edit = pending.value[entryId]?.takeIf { it.isDirty } ?: return
        val storedGrams = storedItems()[entryId]?.quantity?.grams
        if (storedGrams != edit.basedOn) {
            // Somebody else changed the row meanwhile (another device): their value stays, ours is dropped.
            pending.update { it - entryId }
            return
        }
        val portion =
            when (val quantity = edit.quantity) {
                is ItemQuantity.Mass -> Portion.Grams(quantity.grams)
                is ItemQuantity.Household -> Portion.OfUnit(quantity.unitId, quantity.quantity)
            }
        if (actions.update(entryId, portion = portion) is DomainResult.Failure) {
            pending.update { it - entryId }
            effectChannel.send(MealEditEffect.ActionFailed)
        } else {
            // Only if the user did not change it again meanwhile: that newer value is still dirty.
            pending.update { map ->
                val current = map[entryId]
                if (current?.quantity ==
                    edit.quantity
                ) {
                    map + (entryId to current.copy(committedFrom = storedGrams))
                } else {
                    map
                }
            }
        }
    }

    private suspend fun flush() {
        commitJobs.values.forEach { it.cancel() }
        commitJobs.clear()
        pending.value
            .filterValues { it.isDirty }
            .keys
            .toList()
            .forEach { commit(it) }
    }

    private fun delete(entryId: String) {
        // Added before launching: a second tap on the same trash sees it, instead of failing as "already gone".
        if (!deleting.add(entryId)) return
        val name = shownItem(entryId)?.name
        invalid.update { it - entryId }
        commitJobs.remove(entryId)?.cancel()
        viewModelScope.launch {
            try {
                // The row's unsaved portion is written first, so the removed (and later restored) row has the grams
                // that were on screen.
                commit(entryId)
                pending.update { it - entryId }
                when (val result = actions.remove(entryId)) {
                    is DomainResult.Success -> offerUndo(MealUndo.Deleted(result.value, name))
                    is DomainResult.Failure -> effectChannel.send(MealEditEffect.ActionFailed)
                }
            } finally {
                deleting.remove(entryId)
            }
        }
    }

    private fun moveTo(target: String) {
        val entryId = moving.value ?: return
        moving.value = null
        invalid.update { it - entryId }
        val targetName =
            state.value.moveTargets
                .firstOrNull { it.key == target }
                ?.name
        viewModelScope.launch {
            commitJobs.remove(entryId)?.cancel()
            commit(entryId)
            if (actions.update(entryId, mealSlot = target) is DomainResult.Failure) {
                effectChannel.send(MealEditEffect.ActionFailed)
            } else {
                offerUndo(MealUndo.Moved(entryId, fromSlot = slotKey, toSlotName = targetName))
            }
        }
    }

    private suspend fun offerUndo(undo: MealUndo) {
        // Offered again (an equal move, say) means a new chance to undo.
        consumedUndos.remove(undo)
        lastUndo = undo to clock.nowMillis()
        effectChannel.send(MealEditEffect.Undoable(undo))
    }

    private fun undo(undo: MealUndo) {
        // A second tap on the same "Отменить" must not undo twice (a restored row would be duplicated).
        if (!consumedUndos.add(undo)) return
        if (lastUndo?.first == undo) lastUndo = null
        viewModelScope.launch {
            val done = actions.undoMeal(undo)
            if (!done) effectChannel.send(MealEditEffect.ActionFailed)
        }
    }

    private fun done() {
        // A typed value outside the range is not saved, so leaving would silently drop it: the screen says so instead.
        if (closing || invalid.value.isNotEmpty()) return
        closing = true
        viewModelScope.launch {
            flush()
            handOverUndo()
            closeChannel.send(Unit)
        }
    }

    /** An undo whose snackbar is still alive moves to the diary, so closing the editor does not lose it. */
    private fun handOverUndo() {
        lastUndo?.takeIf { clock.nowMillis() - it.second <= DiaryHandoff.UNDO_WINDOW_MILLIS }?.let {
            handoff.post(it.first, offeredAtMillis = it.second)
        }
        lastUndo = null
    }

    override fun onCleared() {
        handOverUndo()
        val leftover = pending.value.filterValues { it.isDirty }.keys
        if (leftover.isNotEmpty()) appScope.launch { leftover.forEach { commit(it) } }
    }
}

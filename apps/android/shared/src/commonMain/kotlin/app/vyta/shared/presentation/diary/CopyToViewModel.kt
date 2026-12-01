package app.vyta.shared.presentation.diary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.diary.CopyDiaryEntries
import app.vyta.shared.diary.DiaryDay
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.EntryStatus
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MacroSums
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.roundToInt

/** What is copied: a whole day, or one meal of it ([slotKey]). */
data class CopyToArgs(
    val date: LocalDate,
    val slotKey: String?,
)

/** The quiet line under the calendar: what the chosen day holds now and what it will hold after copying. */
sealed interface CopyNote {
    /** The chosen day is empty: the copy goes in as it is. */
    data class Empty(
        val date: LocalDate,
    ) : CopyNote

    data class Existing(
        val date: LocalDate,
        val existingKcal: Int,
        val totalKcal: Int,
    ) : CopyNote
}

data class CopyToUiState(
    val args: CopyToArgs,
    /** Name of the copied meal, null when a whole day is copied. */
    val sourceMealName: String?,
    val sourceKcal: Int,
    /** Products of a meal, or meals of a day. */
    val sourceCount: Int,
    val target: LocalDate,
    /** First day of the month the calendar shows. */
    val month: LocalDate,
    val today: LocalDate,
    val daysWithEntries: Set<LocalDate>,
    /** The meals a copied meal can go into; empty for a whole day. */
    val slots: List<MealSlot>,
    val targetSlot: String?,
    val note: CopyNote,
    val busy: Boolean = false,
) {
    val isDay: Boolean get() = args.slotKey == null

    /** Copying a day onto itself, or a meal into its own slot of the same day, would only duplicate it. */
    val isSelfCopy: Boolean
        get() = target == args.date && (args.slotKey == null || targetSlot == args.slotKey)

    val canCopy: Boolean get() = sourceCount > 0 && !busy && !isSelfCopy
}

sealed interface CopyToEvent {
    data class PickDate(
        val date: LocalDate,
    ) : CopyToEvent

    data class PickSlot(
        val key: String,
    ) : CopyToEvent

    data object PreviousMonth : CopyToEvent

    data object NextMonth : CopyToEvent

    data object Confirm : CopyToEvent
}

sealed interface CopyToEffect {
    /** Copied; the screen closes (the diary says so in a snackbar). */
    data object Done : CopyToEffect

    data object Failed : CopyToEffect
}

private data class Source(
    val day: DiaryDay,
    val slots: List<MealSlot>,
)

/** The user's picks that, together with the source, make up the state. */
private data class Picks(
    val target: LocalDate,
    val month: LocalDate,
    val slot: String?,
    val busy: Boolean,
)

private data class Targets(
    val source: Source,
    val dots: Set<LocalDate>,
    val existingKcal: Int,
)

/**
 * "Копировать день в…" / "Копировать <приём> в…": picks the day (and, for a meal, the meal) and copies the confirmed
 * entries as they are. Never writes before [CopyToEvent.Confirm]. The default target is tomorrow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CopyToViewModel(
    private val args: CopyToArgs,
    private val diary: DiaryRepository,
    slotRepo: MealSlotRepository,
    private val copy: CopyDiaryEntries,
    private val messages: UserMessages,
    clock: AppClock,
) : ViewModel() {
    private val today = clock.today()
    private val target = MutableStateFlow(args.date.plus(1, DateTimeUnit.DAY))
    private val month = MutableStateFlow(args.date.plus(1, DateTimeUnit.DAY).firstOfMonth())
    private val targetSlot = MutableStateFlow(args.slotKey)
    private val busy = MutableStateFlow(false)
    private val effectChannel = Channel<CopyToEffect>(Channel.BUFFERED)

    val effects: Flow<CopyToEffect> = effectChannel.receiveAsFlow()

    private val source: Flow<Source> =
        combine(diary.observeDay(args.date), slotRepo.observeSlots()) { day, slots -> Source(day, slots) }

    private val monthDots: Flow<Set<LocalDate>> =
        month.flatMapLatest { first ->
            diary.observeDatesWithEntries(first, first.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY))
        }

    private val targetKcal: Flow<Int> =
        target.flatMapLatest { date -> diary.observeDay(date).map { it.totals.kcal.roundToInt() } }

    val state: StateFlow<CopyToUiState> =
        combine(
            combine(source, monthDots, targetKcal, ::Targets),
            combine(target, month, targetSlot, busy, ::Picks),
        ) { (src, dots, existing), picked ->
            val chosen = picked.target
            val confirmed = src.day.entries.filter { it.status == EntryStatus.CONFIRMED }
            val copied = if (args.slotKey == null) confirmed else confirmed.filter { it.mealSlot == args.slotKey }
            val sourceKcal = MacroSums.of(copied.map { it.toItem() }).kcalRounded
            CopyToUiState(
                args = args,
                sourceMealName = src.slots.firstOrNull { it.key == args.slotKey }?.name,
                sourceKcal = sourceKcal,
                sourceCount = if (args.slotKey == null) copied.map { it.mealSlot }.distinct().size else copied.size,
                target = chosen,
                month = picked.month,
                today = today,
                daysWithEntries = dots,
                slots = if (args.slotKey == null) emptyList() else src.slots.filterNot { it.hidden },
                targetSlot = picked.slot,
                note =
                    if (existing == 0) {
                        CopyNote.Empty(chosen)
                    } else {
                        CopyNote.Existing(chosen, existing, existing + sourceKcal)
                    },
                busy = picked.busy,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initial())

    fun onEvent(event: CopyToEvent) {
        when (event) {
            is CopyToEvent.PickDate -> {
                target.value = event.date
                month.value = event.date.firstOfMonth()
            }

            is CopyToEvent.PickSlot -> {
                targetSlot.value = event.key
            }

            CopyToEvent.PreviousMonth -> {
                month.value = month.value.minus(1, DateTimeUnit.MONTH)
            }

            CopyToEvent.NextMonth -> {
                month.value = month.value.plus(1, DateTimeUnit.MONTH)
            }

            CopyToEvent.Confirm -> {
                confirm()
            }
        }
    }

    private fun confirm() {
        if (state.value.isSelfCopy || !busy.compareAndSet(expect = false, update = true)) return
        val date = target.value
        val slot = args.slotKey
        viewModelScope.launch {
            val result =
                if (slot == null) {
                    copy.copyDay(args.date, date)
                } else {
                    copy.copyMeal(args.date, slot, date, targetSlot.value ?: slot)
                }
            when (result) {
                is DomainResult.Success -> {
                    messages.post(UserMessage.Copied(date))
                    effectChannel.send(CopyToEffect.Done)
                }

                is DomainResult.Failure -> {
                    busy.value = false
                    effectChannel.send(CopyToEffect.Failed)
                }
            }
        }
    }

    private fun initial(): CopyToUiState =
        CopyToUiState(
            args = args,
            sourceMealName = null,
            sourceKcal = 0,
            sourceCount = 0,
            target = target.value,
            month = month.value,
            today = today,
            daysWithEntries = emptySet(),
            slots = emptyList(),
            targetSlot = args.slotKey,
            note = CopyNote.Empty(target.value),
        )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private fun LocalDate.firstOfMonth(): LocalDate = LocalDate(year, month, 1)

private fun DiaryEntry.toItem() = DiaryItem(id, null, ItemQuantity.Mass(grams), snapshot)

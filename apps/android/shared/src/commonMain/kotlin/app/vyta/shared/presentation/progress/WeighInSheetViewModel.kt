package app.vyta.shared.presentation.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.ObserveProfile
import app.vyta.shared.weight.DeleteWeight
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.WeightEntry
import app.vyta.shared.weight.WeightTrendSeries
import app.vyta.shared.weight.roundToStep
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.abs
import kotlin.math.round

/**
 * A weigh-in that differs from the neighbouring one by more than this is asked about once more. Body mass rarely
 * moves by 3 kg between two weigh-ins, so such a number is more often a typo or a wrong day than a real change; the
 * owner chose this threshold, and it only adds a confirmation, never a refusal.
 */
const val JUMP_CONFIRM_KG = 3.0

private const val TENTH = 10.0

/** [JUMP_CONFIRM_KG] in tenths, so the comparison is exact integer arithmetic. */
private const val JUMP_CONFIRM_TENTHS = 30

private val WEIGHT_TEXT = Regex("""\d{1,3}([.,]\d{0,2})?""")

/**
 * The weigh-in sheet: a date (today, yesterday or any past day), a weight in 0,1 kg steps (stepper or typed) and what
 * saving will do to the trend. The first number is the weigh-in already stored for that day, else the last weigh-in,
 * else the profile weight; nothing is saved until the user presses the button. A day that has a value is edited (and
 * can be deleted, which the screen offers to undo).
 */
@Suppress("LongParameterList", "TooManyFunctions") // one small handler per user action
class WeighInSheetViewModel(
    initialDate: LocalDate?,
    private val observeWeights: ObserveWeights,
    private val observeProfile: ObserveProfile,
    private val logWeight: LogWeight,
    private val deleteWeight: DeleteWeight,
    private val clock: AppClock,
) : ViewModel() {
    private val mutableState =
        MutableStateFlow(
            clock.today().let { today ->
                val date = initialDate?.takeIf { it.isAllowed(today) } ?: today
                WeighInUiState(today = today, date = date, dateChoice = choiceOf(date, today))
            },
        )
    val state: StateFlow<WeighInUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<WeighInEffect>(Channel.BUFFERED)
    val effects: Flow<WeighInEffect> = effectChannel.receiveAsFlow()

    private var entries: List<WeightEntry> = emptyList()
    private var profileKg: Double? = null

    /** Once the user changed the number, a change of the date no longer replaces it with a prefill. */
    private var touched = false

    init {
        viewModelScope.launch {
            profileKg = observeProfile().first()?.weightKg
            entries = observeWeights().first()
            mutableState.update { derive(prefilled(it.copy(loading = false))) }
            // Later changes (a sync pull) refresh the consequence without touching what the user typed.
            observeWeights().collect { latest ->
                entries = latest
                mutableState.update { derive(it) }
            }
        }
    }

    fun onEvent(event: WeighInEvent) {
        when (event) {
            WeighInEvent.SelectToday -> setDate(clock.today())
            WeighInEvent.SelectYesterday -> setDate(clock.today().minus(DatePeriod(days = 1)))
            is WeighInEvent.PickDate -> setDate(event.date)
            WeighInEvent.Increase -> step(1)
            WeighInEvent.Decrease -> step(-1)
            is WeighInEvent.TextChanged -> typed(event.text)
            WeighInEvent.Save -> save(confirmed = false)
            WeighInEvent.ConfirmJump -> save(confirmed = true)
            WeighInEvent.DismissJump -> mutableState.update { it.copy(jumpWarning = null) }
            WeighInEvent.Delete -> delete()
        }
    }

    private fun setDate(date: LocalDate) {
        val today = clock.today()
        if (!date.isAllowed(today)) {
            mutableState.update { it.copy(error = WeighInError.INVALID_DATE) }
            return
        }
        mutableState.update {
            val moved =
                it.copy(
                    today = today,
                    date = date,
                    dateChoice = choiceOf(date, today),
                    jumpWarning = null,
                    error = null,
                )
            derive(if (touched) moved else prefilled(moved))
        }
    }

    private fun step(direction: Int) {
        val current = state.value.weightKg ?: return
        touched = true
        val next = roundToStep(current + direction * WeighInUiState.STEP_KG)
        mutableState.update {
            derive(
                it.copy(
                    weightKg = next.coerceIn(WeighInUiState.MIN_KG, WeighInUiState.MAX_KG),
                    input = null,
                    jumpWarning = null,
                    error = null,
                ),
            )
        }
    }

    private fun typed(text: String) {
        touched = true
        val parsed = parse(text)
        mutableState.update { derive(it.copy(weightKg = parsed, input = text, jumpWarning = null, error = null)) }
    }

    private fun save(confirmed: Boolean) {
        val current = state.value
        val weight = current.weightKg
        if (weight == null || !current.canSave) return
        val jump = if (confirmed) null else jumpOf(current.date, weight)
        if (jump != null) {
            mutableState.update { it.copy(jumpWarning = jump) }
            return
        }
        mutableState.update { it.copy(saving = true, jumpWarning = null, error = null) }
        viewModelScope.launch {
            when (val result = logWeight(current.date, weight)) {
                is DomainResult.Success -> {
                    mutableState.update { it.copy(saving = false) }
                    effectChannel.send(WeighInEffect.Saved(result.value, current.existing?.weightKg))
                }

                is DomainResult.Failure -> {
                    mutableState.update { it.copy(saving = false, error = WeighInError.SAVE_FAILED) }
                }
            }
        }
    }

    private fun delete() {
        val existing = state.value.existing ?: return
        viewModelScope.launch {
            when (deleteWeight(existing.date)) {
                is DomainResult.Success -> {
                    effectChannel.send(WeighInEffect.Deleted(WeighInUndo(existing.date, existing.weightKg)))
                }

                is DomainResult.Failure -> {
                    mutableState.update { it.copy(error = WeighInError.DELETE_FAILED) }
                }
            }
        }
    }

    /** The first number for the chosen day: its own weigh-in, the last one, the profile weight, or nothing. */
    private fun prefilled(s: WeighInUiState): WeighInUiState {
        val own = entries.firstOrNull { it.date == s.date }
        val last = entries.lastOrNull()
        val profile = profileKg
        return when {
            own != null -> s.copy(weightKg = own.weightKg, input = null, prefill = WeightPrefill.EXISTING)
            last != null -> s.copy(weightKg = last.weightKg, input = null, prefill = WeightPrefill.LAST_WEIGH_IN)
            profile != null -> s.copy(weightKg = roundToStep(profile), input = null, prefill = WeightPrefill.PROFILE)
            else -> s.copy(weightKg = null, input = null, prefill = WeightPrefill.NONE)
        }
    }

    /** Fills in what depends on the stored weigh-ins: the day's own value, the trend consequence and the aside. */
    private fun derive(s: WeighInUiState): WeighInUiState {
        val weight = s.weightKg
        val existing = entries.firstOrNull { it.date == s.date }
        return s.copy(
            existing = existing,
            consequence = if (weight == null) TrendConsequence.None else consequence(s.date, weight),
            secondary = if (weight == null) null else secondary(s.date, weight, existing),
        )
    }

    private fun consequence(date: LocalDate, weight: Double): TrendConsequence {
        val before = WeightTrendSeries.of(entries).lastOrNull() ?: return TrendConsequence.Starts(weight)
        val withNew = entries.filter { it.date != date } + WeightEntry(date, weight, 0L, 0L)
        val after = WeightTrendSeries.of(withNew.sortedBy { it.date }).last()
        val from = roundToStep(before.trendKg)
        val to = roundToStep(after.trendKg)
        return if (from == to) TrendConsequence.Unchanged(from) else TrendConsequence.Moves(from, to)
    }

    private fun secondary(
        date: LocalDate,
        weight: Double,
        existing: WeightEntry?,
    ): SecondaryLine? {
        val previous = entries.lastOrNull { it.date < date }
        return when {
            existing != null -> {
                SecondaryLine.Replaces(existing.weightKg)
            }

            previous != null -> {
                SecondaryLine.DiffFromLast(
                    round((weight - previous.weightKg) * TENTH) / TENTH,
                    previous.weightKg,
                    previous.date,
                )
            }

            else -> {
                null
            }
        }
    }

    /** Against the nearest earlier weigh-in, else the nearest later one, else the profile weight. */
    private fun jumpOf(date: LocalDate, weight: Double): JumpWarning? {
        val reference =
            entries.lastOrNull { it.date < date }?.weightKg
                ?: entries.firstOrNull { it.date > date }?.weightKg
                ?: profileKg?.let { roundToStep(it) }
                ?: return null
        val deltaTenths = tenths(weight) - tenths(reference)
        return if (abs(deltaTenths) > JUMP_CONFIRM_TENTHS) JumpWarning(reference, deltaTenths / TENTH) else null
    }

    private fun tenths(kg: Double): Int = round(kg * TENTH).toInt()

    /** Null for text that is not a weight, or one outside 30..300 kg; a valid one is rounded to 0,1 kg. */
    private fun parse(text: String): Double? {
        val trimmed = text.trim()
        val value = if (WEIGHT_TEXT.matches(trimmed)) trimmed.replace(',', '.').toDoubleOrNull() else null
        return value?.let(::roundToStep)?.takeIf { it >= WeighInUiState.MIN_KG && it <= WeighInUiState.MAX_KG }
    }

    private fun LocalDate.isAllowed(today: LocalDate) = this <= today && this >= LogWeight.MIN_WEIGH_IN_DATE

    private fun choiceOf(date: LocalDate, today: LocalDate): DateChoice =
        when (date) {
            today -> DateChoice.TODAY
            today.minus(DatePeriod(days = 1)) -> DateChoice.YESTERDAY
            else -> DateChoice.OTHER
        }
}

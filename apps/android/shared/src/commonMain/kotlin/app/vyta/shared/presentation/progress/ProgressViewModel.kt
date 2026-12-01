package app.vyta.shared.presentation.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.todayFlow
import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.ObserveIntakeSeries
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.WeightEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

private const val STOP_TIMEOUT_MILLIS = 5_000L

/** Local-first: everything comes from the database, so the screen works the same offline. */
private class Inputs(
    val today: LocalDate,
    val entries: List<WeightEntry>,
    val plans: List<SavedPlan>,
    val profileWeightKg: Double?,
    val range: ProgressRange,
)

private data class ViewFlags(
    val showTable: Boolean = false,
    val tableExpanded: Boolean = false,
)

/**
 * The progress screen: weight and trend, intake against the norm, the latest weigh-ins. Recomputed on every local
 * change (weigh-in, food, plan) and when the day rolls over. The range only slices the data: the trend is computed
 * over the whole history first.
 */
@Suppress("LongParameterList")
class ProgressViewModel(
    private val observeWeights: ObserveWeights,
    private val observeIntake: ObserveIntakeSeries,
    private val profiles: ProfileRepository,
    private val logWeight: LogWeight,
    private val clock: AppClock,
    /** Where the chart maths runs, off the main thread. */
    private val compute: CoroutineDispatcher,
) : ViewModel() {
    private val range = MutableStateFlow(ProgressRange.DEFAULT)
    private val flags = MutableStateFlow(ViewFlags())
    private val effectChannel = Channel<ProgressEffect>(Channel.BUFFERED)
    val effects: Flow<ProgressEffect> = effectChannel.receiveAsFlow()

    val state: StateFlow<ProgressUiState> =
        combine(content(), range, flags) { content, range, flags ->
            ProgressUiState(
                loading = false,
                range = range,
                today = content.today,
                weight = content.weight,
                intake = content.intake,
                history = content.history,
                showTable = flags.showTable,
                tableExpanded = flags.tableExpanded,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            ProgressUiState(today = clock.today()),
        )

    private class Content(
        val today: LocalDate,
        val weight: WeightChartUi,
        val intake: IntakeChartUi,
        val history: HistoryUi,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun content(): Flow<Content> =
        combine(
            todayFlow(clock),
            observeWeights(),
            profiles.observePlans(),
            profiles.observeProfile().map { it?.weightKg },
            range,
        ) { today, entries, plans, profileWeight, range -> Inputs(today, entries, plans, profileWeight, range) }
            .flatMapLatest { inputs ->
                val from = intakeWindowStart(inputs.range, inputs.today, inputs.entries, inputs.plans)
                observeIntake(from, inputs.today).map { days -> build(inputs, days) }
            }.flowOn(compute)

    private fun build(inputs: Inputs, days: List<DayIntake>): Content {
        val plan = inputs.plans.lastOrNull { it.validFrom <= inputs.today }
        return Content(
            today = inputs.today,
            weight =
                ProgressBuilder.weight(
                    inputs.range,
                    inputs.today,
                    inputs.entries,
                    plan?.targetWeightKg,
                    inputs.profileWeightKg,
                ),
            intake = ProgressBuilder.intake(inputs.range, days, plan?.kcalTarget),
            history = ProgressBuilder.history(inputs.entries),
        )
    }

    fun onEvent(event: ProgressEvent) {
        when (event) {
            is ProgressEvent.SelectRange -> range.value = event.range
            is ProgressEvent.OpenWeighIn -> effectChannel.trySend(ProgressEffect.ShowWeighIn(event.date))
            ProgressEvent.ToggleTable -> flags.update { ViewFlags(showTable = !it.showTable) }
            ProgressEvent.ExpandTable -> flags.update { it.copy(tableExpanded = true) }
            ProgressEvent.CollapseTable -> flags.update { it.copy(tableExpanded = false) }
            is ProgressEvent.UndoDelete -> undoDelete(event.undo)
        }
    }

    /** Re-logs the exact old value; the date and range rules of [LogWeight] still apply. */
    private fun undoDelete(undo: WeighInUndo) {
        viewModelScope.launch {
            val result = logWeight(undo.date, undo.weightKg)
            if (result is DomainResult.Failure) effectChannel.send(ProgressEffect.UndoFailed)
        }
    }
}

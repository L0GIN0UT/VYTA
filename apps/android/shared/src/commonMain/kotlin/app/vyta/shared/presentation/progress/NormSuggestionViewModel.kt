package app.vyta.shared.presentation.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.todayFlow
import app.vyta.shared.weight.AcceptNormSuggestion
import app.vyta.shared.weight.AcceptedNorm
import app.vyta.shared.weight.DismissNormSuggestion
import app.vyta.shared.weight.NORM_REVIEW_INTERVAL_DAYS
import app.vyta.shared.weight.NormSuggestion
import app.vyta.shared.weight.NormSuggestionState
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.STALE_SUGGESTION
import app.vyta.shared.weight.SuggestNorm
import app.vyta.shared.weight.UndoAcceptNorm
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Weigh-ins, plan and profile can change in bursts (a sync pull brings many rows): the norm is recomputed once the
 * changes have been quiet for this long. The first computation runs at once.
 */
const val NORM_RECOMPUTE_DEBOUNCE_MILLIS = 400L

private const val STOP_TIMEOUT_MILLIS = 5_000L

/** [NormSuggestionGateway] over the real use cases. */
class DefaultNormSuggestionGateway(
    private val suggest: SuggestNorm,
    private val accept: AcceptNormSuggestion,
    private val undo: UndoAcceptNorm,
    private val dismiss: DismissNormSuggestion,
    private val clock: AppClock,
) : NormSuggestionGateway {
    override suspend fun current(): NormSuggestionState = suggest()

    override suspend fun accept(suggestion: NormSuggestion, allowBelowFloor: Boolean): DomainResult<AcceptedNorm> =
        accept.acceptUndoable(suggestion, allowBelowFloor)

    override suspend fun undo(accepted: AcceptedNorm): DomainResult<SavedPlan> = undo.invoke(accepted)

    override suspend fun keep(): LocalDate = dismiss()
}

/**
 * The new-norm card, shared by the diary (proposal only) and the progress screen (every state). It recomputes when the
 * day changes and when weigh-ins, the plan or the profile change (debounced), so the shown proposal is always for
 * today. An accept that finds the plan changed meanwhile recomputes and says so instead of overwriting.
 */
@Suppress("LongParameterList", "TooManyFunctions") // one small handler per user action
class NormSuggestionViewModel(
    private val gateway: NormSuggestionGateway,
    private val profiles: ProfileRepository,
    private val observeWeights: ObserveWeights,
    private val eatenOn: EatenOn,
    private val clock: AppClock,
) : ViewModel() {
    /** What the user did with the card; the card itself is computed while somebody watches it. */
    private val local = MutableStateFlow(NormSuggestionUiState())

    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * The proposal an accept or keep is in flight (or done) for; its buttons stay off until another card shows. Like
     * every handler here it is touched on the main dispatcher only (`viewModelScope`); the compare-and-set on [local]
     * is what makes a second tap in the same instant find the lock taken.
     */
    private var lockedOn: NormSuggestion? = null

    /** Takes the in-flight lock atomically: a second tap before the first finished finds it taken. */
    private fun tryLock(proposal: NormSuggestion): Boolean {
        while (true) {
            val current = local.value
            if (current.accepting) return false
            if (local.compareAndSet(current, current.copy(accepting = true))) {
                lockedOn = proposal
                return true
            }
        }
    }

    private fun release() {
        lockedOn = null
        local.update { it.copy(accepting = false) }
    }

    /** Live only while observed: the recomputation stops with the screen, like the other state flows. */
    val state: StateFlow<NormSuggestionUiState> =
        combine(cards(), local, eatenToday()) { card, flags, eaten ->
            flags.copy(
                card = if (card is NormCardUi.Proposal) card.copy(eatenTodayKcal = eaten) else card,
                belowFloorOpen = flags.belowFloorOpen && (card as? NormCardUi.Proposal)?.suggestion?.belowFloor != null,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), NormSuggestionUiState())
    private val effectChannel = Channel<NormEffect>(Channel.BUFFERED)
    val effects: Flow<NormEffect> = effectChannel.receiveAsFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun cards(): Flow<NormCardUi> =
        triggers()
            .mapLatest { evaluate() }
            .onEach { card ->
                // The in-flight lock holds until a different card arrives: the plan or the review changed.
                val locked = lockedOn
                if (locked != null && (card as? NormCardUi.Proposal)?.suggestion != locked) release()
            }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun triggers(): Flow<Unit> {
        val changes =
            combine(
                todayFlow(clock),
                profiles.observeProfile(),
                profiles.observePlans(),
                observeWeights(),
            ) { _, _, _, _ -> }
        // Data changes wait for quiet (the first one does not); an explicit refresh (after accept, keep or undo)
        // runs at once. `first` belongs to one subscription, so a screen that returns is not delayed.
        val settled =
            flow {
                var first = true
                emitAll(
                    changes.transformLatest {
                        if (first) first = false else delay(NORM_RECOMPUTE_DEBOUNCE_MILLIS)
                        emit(Unit)
                    },
                )
            }
        return merge(settled, refresh)
    }

    /**
     * What was eaten today, live: the remaining-kcal line follows the diary without waiting for the debounced
     * recompute of the proposal, and moves on with the date.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun eatenToday(): Flow<Int> = todayFlow(clock).flatMapLatest { eatenOn.observe(it) }

    private suspend fun evaluate(): NormCardUi =
        when (val result = gateway.current()) {
            NormSuggestionState.NoPlan, NormSuggestionState.Invalid -> {
                NormCardUi.Hidden
            }

            is NormSuggestionState.NotDue -> {
                NormCardUi.NextCheck(result.dueOn)
            }

            is NormSuggestionState.Insufficient -> {
                NormCardUi.Insufficient(result.reason, GoalsConfig().windowDays)
            }

            is NormSuggestionState.Unchanged -> {
                NormCardUi.Fine(
                    result.currentKcal,
                    result.checkedOn,
                    result.checkedOn.plus(DatePeriod(days = NORM_REVIEW_INTERVAL_DAYS)),
                )
            }

            is NormSuggestionState.Proposal -> {
                NormCardUi.Proposal(result.suggestion, eatenTodayKcal = null)
            }
        }

    fun onEvent(event: NormEvent) {
        when (event) {
            NormEvent.Accept -> accept(allowBelowFloor = false)
            NormEvent.OpenBelowFloor -> openBelowFloor()
            NormEvent.CloseBelowFloor -> local.update { it.copy(belowFloorOpen = false) }
            NormEvent.ConfirmBelowFloor -> accept(allowBelowFloor = true)
            NormEvent.Keep -> keep()
            is NormEvent.Undo -> undo(event.accepted)
            NormEvent.OpenDetails -> local.update { it.copy(detailsOpen = true) }
            NormEvent.CloseDetails -> local.update { it.copy(detailsOpen = false) }
            NormEvent.DismissNotice -> local.update { it.copy(notice = null) }
        }
    }

    private fun openBelowFloor() {
        val proposal = state.value.card as? NormCardUi.Proposal ?: return
        if (proposal.suggestion.belowFloor != null) local.update { it.copy(belowFloorOpen = true) }
    }

    private fun belowFloorConfirmable(current: NormSuggestionUiState, proposal: NormCardUi.Proposal): Boolean =
        current.belowFloorOpen && proposal.suggestion.belowFloor != null

    @Suppress("ReturnCount") // three guards, each a one-line early exit
    private fun accept(allowBelowFloor: Boolean) {
        val current = state.value
        val proposal = current.card as? NormCardUi.Proposal ?: return
        // Below the floor only through the confirmation sheet, and only when the domain offered that option.
        if (allowBelowFloor && !belowFloorConfirmable(current, proposal)) return
        if (!tryLock(proposal.suggestion)) return
        viewModelScope.launch {
            when (val result = gateway.accept(proposal.suggestion, allowBelowFloor)) {
                is DomainResult.Success -> {
                    local.update { it.copy(belowFloorOpen = false, notice = null) }
                    val plan = result.value.plan
                    effectChannel.send(NormEffect.Accepted(plan.kcalTarget, plan.belowFloorConfirmed, result.value))
                    refresh.tryEmit(Unit)
                }

                is DomainResult.Failure -> {
                    onAcceptFailed(result.error)
                }
            }
        }
    }

    private suspend fun onAcceptFailed(error: DomainError) {
        val stale = error is DomainError.Invalid && error.field == STALE_SUGGESTION
        lockedOn = null
        local.update {
            it.copy(
                accepting = false,
                belowFloorOpen = false,
                notice = if (stale) NormNotice.STALE_RECOMPUTED else it.notice,
            )
        }
        if (stale) refresh.tryEmit(Unit) else effectChannel.send(NormEffect.Failed(NormFailure.ACCEPT))
    }

    private fun keep() {
        val proposal = state.value.card as? NormCardUi.Proposal ?: return
        if (!tryLock(proposal.suggestion)) return
        viewModelScope.launch {
            val next = gateway.keep()
            local.update { it.copy(belowFloorOpen = false) }
            effectChannel.send(NormEffect.Kept(next))
            refresh.tryEmit(Unit)
        }
    }

    private fun undo(accepted: AcceptedNorm) {
        viewModelScope.launch {
            when (val result = gateway.undo(accepted)) {
                is DomainResult.Success -> {
                    effectChannel.send(NormEffect.UndoDone)
                    refresh.tryEmit(Unit)
                }

                is DomainResult.Failure -> {
                    val stale = result.error is DomainError.Invalid && result.error.field == STALE_SUGGESTION
                    effectChannel.send(NormEffect.Failed(if (stale) NormFailure.UNDO_STALE else NormFailure.UNDO))
                }
            }
        }
    }
}

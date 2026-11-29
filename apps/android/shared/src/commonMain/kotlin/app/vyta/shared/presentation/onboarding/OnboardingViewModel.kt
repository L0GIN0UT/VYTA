package app.vyta.shared.presentation.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.KcalRounding
import app.vyta.shared.goals.Plan
import app.vyta.shared.goals.PlanCalculator
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.PlanResult
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.NoopLogger
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/** The form the user filled in, kept in the saved state handle so a killed process resumes on the same step. */
@Serializable
internal data class OnboardingDraft(
    val step: OnboardingStep,
    val sex: Sex?,
    val ageYears: Int,
    val heightCm: Int,
    val weightKg: Double,
    val activity: ActivityLevel,
    val goal: GoalChoice,
    val paceKgPerWeek: Double,
    val targetOverrideKg: Double?,
    val paceAcknowledged: Boolean,
    /** The lower norm was kept in the floor dialog: the result screen is rebuilt with it. */
    val pendingAllowBelowFloor: Boolean,
)

/**
 * The whole onboarding (about you, activity, goal, plan result) and goal editing as one step machine, so the
 * draft lives in one place and one back handler walks the steps. [mode] comes from the route: editing prefills the
 * form from the stored plan (unless a draft of this very editing session survived a process death); finishing then
 * closes the flow, whereas the first plan makes the root graph switch by itself.
 */
@Suppress("TooManyFunctions", "LongParameterList") // injected collaborators plus the route mode and saved state
class OnboardingViewModel(
    private val mode: OnboardingFlowMode,
    private val profiles: ProfileRepository,
    private val savePlan: SavePlan,
    private val auth: AuthRepository,
    private val clock: AppClock,
    private val saved: SavedStateHandle = SavedStateHandle(),
    private val logger: SyncLogger = NoopLogger,
) : ViewModel() {
    private val config = GoalsConfig()
    private val editing = mode == OnboardingFlowMode.EDIT_GOAL
    private val draft = readDraft()
    private val mutableState =
        MutableStateFlow(
            OnboardingUiState(today = clock.today(), editing = editing, loading = editing && draft == null),
        )
    val state: StateFlow<OnboardingUiState> = mutableState.asStateFlow()

    private val effectChannel = Channel<OnboardingEffect>(Channel.BUFFERED)
    val effects: Flow<OnboardingEffect> = effectChannel.receiveAsFlow()

    /** Whether the plan on the result screen was computed with the lower norm kept (saved the same way). */
    private var pendingAllowBelowFloor = draft?.pendingAllowBelowFloor ?: false

    init {
        when {
            draft != null -> restore(draft)
            editing -> viewModelScope.launch { prefillFromStoredPlan() }
        }
    }

    private fun readDraft(): OnboardingDraft? {
        val text = saved.get<String>(DRAFT_KEY) ?: return null
        return try {
            Json.decodeFromString<OnboardingDraft>(text)
        } catch (e: SerializationException) {
            logger.warn("onboarding draft discarded: ${e::class.simpleName}")
            null
        } catch (e: IllegalArgumentException) {
            logger.warn("onboarding draft discarded: ${e::class.simpleName}")
            null
        }
    }

    private fun persist() {
        val s = mutableState.value
        val draft =
            OnboardingDraft(
                s.step,
                s.sex,
                s.ageYears,
                s.heightCm,
                s.weightKg,
                s.activity,
                s.goal,
                s.paceKgPerWeek,
                s.targetOverrideKg,
                s.paceAcknowledged,
                pendingAllowBelowFloor,
            )
        saved[DRAFT_KEY] = Json.encodeToString(OnboardingDraft.serializer(), draft)
    }

    private fun restore(draft: OnboardingDraft) {
        val resultStep = draft.step == OnboardingStep.RESULT
        mutableState.update {
            it.copy(
                step = if (resultStep) OnboardingStep.GOAL else draft.step,
                sex = draft.sex,
                ageYears = draft.ageYears,
                heightCm = draft.heightCm,
                weightKg = draft.weightKg,
                activity = draft.activity,
                goal = draft.goal,
                paceKgPerWeek = draft.paceKgPerWeek,
                targetOverrideKg = draft.targetOverrideKg,
                paceAcknowledged = draft.paceAcknowledged,
            )
        }
        // The result screen is derived data: rebuild it from the form instead of storing it.
        if (resultStep) calculate(allowBelowFloor = draft.pendingAllowBelowFloor, floorAccepted = true)
    }

    private suspend fun prefillFromStoredPlan() {
        val plan = profiles.plans().lastOrNull()
        val profile = profiles.observeProfile().first()
        if (plan == null || profile == null) {
            mutableState.update { it.copy(loading = false) }
            return
        }
        val goal =
            when (plan.goalType) {
                GoalType.CUT -> GoalChoice.CUT
                GoalType.GAIN -> GoalChoice.GAIN
                GoalType.MAINTAIN -> GoalChoice.MAINTAIN
            }
        val pace = if (goal == GoalChoice.MAINTAIN) GoalMath.defaultPace(GoalChoice.CUT) else abs(plan.rateKgPerWeek)
        edit {
            copy(
                loading = false,
                sex = profile.sex,
                ageYears = profile.ageOn(clock.today()),
                heightCm = profile.heightCm.roundToInt(),
                weightKg = profile.weightKg,
                activity = profile.activity,
                goal = goal,
                paceKgPerWeek = pace,
                targetOverrideKg = plan.targetWeightKg,
            )
        }
    }

    fun onEvent(event: OnboardingEvent) {
        when (event) {
            is OnboardingEvent.SexSelected -> edit { copy(sex = event.sex) }
            is OnboardingEvent.AgeChanged -> edit { copy(ageYears = clampAge(event.years)) }
            is OnboardingEvent.HeightChanged -> edit { copy(heightCm = clampHeight(event.cm)) }
            is OnboardingEvent.WeightChanged -> edit { copy(weightKg = clampWeight(event.kg)) }
            OnboardingEvent.AboutNext -> aboutNext()
            is OnboardingEvent.ActivitySelected -> edit { copy(activity = event.level) }
            OnboardingEvent.ActivityNext -> edit { copy(step = OnboardingStep.GOAL) }
            OnboardingEvent.Back -> back()
            OnboardingEvent.ToStart -> toStart()
            else -> onGoalEvent(event)
        }
    }

    private fun onGoalEvent(event: OnboardingEvent) {
        when (event) {
            is OnboardingEvent.GoalSelected -> selectGoal(event.goal)
            is OnboardingEvent.PaceSelected -> edit { copy(paceKgPerWeek = event.kgPerWeek, paceAcknowledged = false) }
            is OnboardingEvent.TargetChanged -> edit { copy(targetOverrideKg = clampTarget(event.kg)) }
            is OnboardingEvent.PaceAcknowledged -> edit { copy(paceAcknowledged = event.value) }
            OnboardingEvent.Calculate -> calculate(allowBelowFloor = false, floorAccepted = false)
            OnboardingEvent.FloorChoose -> chooseFloor()
            OnboardingEvent.FloorKeep -> keepLowerNorm()
            OnboardingEvent.FloorDismiss -> edit { copy(floorDialog = null) }
            OnboardingEvent.StartDiary -> save()
            else -> Unit
        }
    }

    private fun clampAge(years: Int) = years.coerceIn(OnboardingUiState.MIN_AGE, OnboardingUiState.MAX_AGE)

    private fun clampHeight(cm: Int) = cm.coerceIn(BodyProfile.MIN_HEIGHT_CM.toInt(), BodyProfile.MAX_HEIGHT_CM.toInt())

    private fun clampWeight(kg: Double) = roundTenth(kg).coerceIn(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG)

    private fun clampTarget(kg: Double) = roundHalf(kg).coerceIn(GoalMath.MIN_TARGET_KG, GoalMath.MAX_TARGET_KG)

    private fun edit(change: OnboardingUiState.() -> OnboardingUiState) {
        mutableState.update { it.change() }
        persist()
    }

    /**
     * From the adults-only screen. First run: back to the welcome screen by signing out. Editing: the user is
     * already signed in with a valid plan, so the editor just closes.
     */
    private fun toStart() {
        if (editing) {
            effectChannel.trySend(OnboardingEffect.Close)
        } else {
            viewModelScope.launch { auth.logout() }
        }
    }

    private fun aboutNext() {
        val current = mutableState.value
        if (current.aboutBlock != null) return
        val next = if (current.ageYears < BodyProfile.MIN_AGE_YEARS) OnboardingStep.UNDER18 else OnboardingStep.ACTIVITY
        edit { copy(step = next) }
    }

    private fun selectGoal(goal: GoalChoice) {
        edit {
            copy(
                goal = goal,
                paceKgPerWeek = GoalMath.defaultPace(goal),
                targetOverrideKg = null,
                paceAcknowledged = false,
            )
        }
    }

    private fun back() {
        val current = mutableState.value
        when (current.step) {
            OnboardingStep.ABOUT -> if (current.editing) effectChannel.trySend(OnboardingEffect.Close)
            OnboardingStep.UNDER18 -> edit { copy(step = OnboardingStep.ABOUT) }
            OnboardingStep.ACTIVITY -> edit { copy(step = OnboardingStep.ABOUT) }
            OnboardingStep.GOAL -> edit { copy(step = OnboardingStep.ACTIVITY) }
            OnboardingStep.RESULT -> edit { copy(step = OnboardingStep.GOAL, preview = null, saveError = null) }
        }
    }

    // --- plan ---------------------------------------------------------------------------------------------------

    private fun signedPace(state: OnboardingUiState): Double =
        when (state.goal) {
            GoalChoice.CUT -> -state.effectivePace
            GoalChoice.GAIN -> state.effectivePace
            GoalChoice.MAINTAIN -> 0.0
        }

    /** Null while a required answer is missing (the screens do not allow it, but a restored draft might). */
    private fun inputOf(state: OnboardingUiState, allowBelowFloor: Boolean): PlanInput? {
        val sex = state.sex ?: return null
        return PlanInput(
            sex = sex,
            ageYears = state.ageYears,
            heightCm = state.heightCm.toDouble(),
            weightKg = state.weightKg,
            activity = state.activity,
            rateKgPerWeek = signedPace(state),
            allowBelowFloor = allowBelowFloor,
            targetWeightKg = state.targetWeightKg,
            acknowledgeAggressivePace = state.paceAcknowledged,
        )
    }

    @Suppress("ReturnCount")
    private fun calculate(allowBelowFloor: Boolean, floorAccepted: Boolean) {
        val state = mutableState.value
        if (state.step != OnboardingStep.GOAL || state.goalBlock != null) return
        if (state.floorDialog != null && !floorAccepted) return
        val input = inputOf(state, allowBelowFloor)
        if (input == null) {
            edit { copy(saveError = SaveError.FAILED) }
            return
        }
        val body = BodyProfile(input.sex, input.ageYears, input.heightCm, input.weightKg)
        val result =
            PlanCalculator.initialPlan(body, input.activity, input.rateKgPerWeek, input.macros, allowBelowFloor, config)
        when (result) {
            is PlanResult.Success -> handlePlan(state, input, result.plan, allowBelowFloor, floorAccepted)
            is PlanResult.Unsupported -> edit { copy(step = OnboardingStep.UNDER18) }
            is PlanResult.Invalid -> edit { copy(saveError = SaveError.FAILED) }
        }
    }

    private fun handlePlan(
        state: OnboardingUiState,
        input: PlanInput,
        plan: Plan,
        allowBelowFloor: Boolean,
        floorAccepted: Boolean,
    ) {
        val below = plan.warnings.filterIsInstance<PlanWarning.BelowFloor>().firstOrNull()
        if (below != null && below.clamped && !floorAccepted) {
            edit { copy(floorDialog = floorDialogOf(state, input, plan, below), saveError = null) }
            return
        }
        pendingAllowBelowFloor = allowBelowFloor
        edit {
            copy(
                step = OnboardingStep.RESULT,
                preview = previewOf(state, input, plan),
                saveError = null,
                floorDialog = null,
            )
        }
    }

    private fun floorDialogOf(
        state: OnboardingUiState,
        input: PlanInput,
        plan: Plan,
        below: PlanWarning.BelowFloor,
    ): FloorDialog {
        val floorConstant = if (input.sex == Sex.FEMALE) config.floorKcalFemale else config.floorKcalMale
        val requested = KcalRounding.toNearestTen(plan.tdee + config.dailyDelta(input.rateKgPerWeek))
        return FloorDialog(
            requestedKcal = requested,
            floorKcal = below.floorKcal,
            hardMinKcal = config.hardMinKcal,
            goal = state.goal,
            // The same rounding as the norm itself decides "too low to keep", not the raw number.
            hard = requested < config.hardMinKcal,
            floorIsBmr = plan.bmr > floorConstant,
            tdeeKcal = plan.tdee.roundToInt(),
            requestedKgPerWeek = input.rateKgPerWeek,
            floorKgPerWeek = plan.effectiveRateKgPerWeek(config),
        )
    }

    private fun previewOf(
        state: OnboardingUiState,
        input: PlanInput,
        plan: Plan,
    ): PlanPreview {
        val target = input.targetWeightKg
        val today = state.today ?: clock.today()
        val effective = plan.effectiveRateKgPerWeek(config)
        val (date, showYear) =
            if (target == null) null to false else GoalMath.dateFor(input.weightKg, target, effective, today)
        // Saving would add this warning; the result screen must already say so
        // (a floor above TDEE moves away from the goal).
        val unreachable = if (target != null && date == null) listOf(PlanWarning.TargetUnreachable) else emptyList()
        return PlanPreview(
            kcal = plan.kcalTarget,
            proteinG = plan.proteinG,
            fatG = plan.fatG,
            carbG = plan.carbG,
            goal = state.goal,
            kgPerWeek = input.rateKgPerWeek,
            effectiveKgPerWeek = effective,
            targetWeightKg = target,
            goalDate = date,
            goalDateShowYear = showYear,
            diffKg = target?.let { abs(it - input.weightKg) },
            bmrKcal = plan.bmr,
            tdeeKcal = plan.tdee,
            activity = input.activity,
            deltaKcal = plan.dailyDeltaKcal,
            warnings = plan.warnings + unreachable,
        )
    }

    private fun chooseFloor() {
        if (mutableState.value.floorDialog == null) return
        calculate(allowBelowFloor = false, floorAccepted = true)
    }

    private fun keepLowerNorm() {
        val dialog = mutableState.value.floorDialog ?: return
        if (dialog.hard) return
        calculate(allowBelowFloor = true, floorAccepted = true)
    }

    private fun save() {
        val state = mutableState.value
        if (state.saving || state.step != OnboardingStep.RESULT || state.preview == null) return
        val input = inputOf(state, pendingAllowBelowFloor)
        if (input == null) {
            edit { copy(saveError = SaveError.FAILED) }
            return
        }
        edit { copy(saving = true, saveError = null) }
        viewModelScope.launch {
            when (val result = savePlan(input)) {
                is DomainResult.Success -> {
                    edit { copy(saving = false) }
                    if (state.editing) effectChannel.trySend(OnboardingEffect.Close)
                }

                is DomainResult.Failure -> {
                    edit { copy(saving = false, saveError = saveErrorOf(result.error)) }
                }
            }
        }
    }

    private fun saveErrorOf(error: DomainError): SaveError =
        when ((error as? DomainError.Invalid)?.field) {
            PlanField.TARGET_WEIGHT -> SaveError.TARGET_WEIGHT
            PlanField.PACE_UNCONFIRMED -> SaveError.PACE_UNCONFIRMED
            else -> SaveError.FAILED
        }

    private fun roundTenth(value: Double) = (value * TENTH).roundToInt() / TENTH

    private fun roundHalf(value: Double) = (value * 2).roundToInt() / 2.0

    private companion object {
        const val TENTH = 10.0
        const val DRAFT_KEY = "onboarding_draft"
    }
}

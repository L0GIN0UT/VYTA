package app.vyta.shared.presentation.goal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.GoalMath
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** The "Данные о себе" line under the goal: what the plan was calculated from. */
data class AboutSummary(
    val ageYears: Int,
    val heightCm: Int,
    val activity: ActivityLevel,
)

/** The soft note under the paces; none of them blocks saving. */
sealed interface GoalNote {
    /** The calorie floor raised the norm of the selected pace, so the goal takes longer. */
    data class FloorRaised(
        val floorKcal: Int,
        val paceKgPerWeek: Double,
        val date: LocalDate?,
        val dateShowYear: Boolean,
    ) : GoalNote

    /** A gain pace faster than muscle follows. */
    data object FastGain : GoalNote

    /** Maintain: eat what you burn. */
    data class Hold(
        val kcal: Int,
    ) : GoalNote
}

/** The line under the target weight. */
sealed interface TargetHint {
    data class Estimate(
        val currentKg: Double,
        val weighedOn: LocalDate?,
        val diffKg: Double,
    ) : TargetHint

    /** Cut needs a target below, gain above [currentKg]. */
    data class WrongSide(
        val goal: GoalChoice,
        val currentKg: Double,
    ) : TargetHint
}

enum class EditGoalError { TARGET_WEIGHT, FAILED }

data class EditGoalUiState(
    val loading: Boolean = true,
    /** No plan or profile yet: nothing to edit. */
    val missing: Boolean = false,
    val goal: GoalChoice = GoalChoice.CUT,
    val paceKgPerWeek: Double = GoalMath.defaultPace(GoalChoice.CUT),
    val targetKg: Double? = null,
    val weightKg: Double = 0.0,
    val rows: List<PaceRowPreview> = emptyList(),
    val hint: TargetHint? = null,
    val note: GoalNote? = null,
    /** The norm of the selected option: what the button promises. */
    val kcal: Int? = null,
    val changed: Boolean = false,
    val saving: Boolean = false,
    val error: EditGoalError? = null,
    val about: AboutSummary? = null,
) {
    val canSave: Boolean
        get() = !loading && !missing && changed && !saving && hint !is TargetHint.WrongSide && kcal != null
}

sealed interface EditGoalEvent {
    data class GoalSelected(
        val goal: GoalChoice,
    ) : EditGoalEvent

    data class PaceSelected(
        val kgPerWeek: Double,
    ) : EditGoalEvent

    data class TargetChanged(
        val kg: Double,
    ) : EditGoalEvent

    data object Save : EditGoalEvent
}

sealed interface EditGoalEffect {
    data object Close : EditGoalEffect
}

/**
 * Goal type, target weight and pace on ONE screen (docs/product-spec.md 3.1, "Flow v8"): every pace row shows the
 * norm and the date it leads to ([PaceRowPreviews]), so the trade-off is visible before saving. Saving writes a new
 * plan valid from today through [SavePlan]; the body data of the stored profile are not touched.
 */
@Suppress("TooManyFunctions") // one small handler per step of the editor
class EditGoalViewModel(
    private val profiles: ProfileRepository,
    private val savePlan: SavePlan,
    private val clock: AppClock,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EditGoalUiState())
    val state: StateFlow<EditGoalUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<EditGoalEffect>(Channel.BUFFERED)
    val effects: Flow<EditGoalEffect> = effectChannel.receiveAsFlow()

    private var profile: UserProfile? = null
    private var plan: SavedPlan? = null
    private var original: Selection? = null
    private var selection: Selection? = null

    private data class Selection(
        val goal: GoalChoice,
        val pace: Double,
        val target: Double?,
    )

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val storedProfile = profiles.observeProfile().first()
        val storedPlan = profiles.plans().lastOrNull()
        if (storedProfile == null || storedPlan == null) {
            mutableState.update { it.copy(loading = false, missing = true) }
            return
        }
        profile = storedProfile
        plan = storedPlan
        val first = selectionOf(storedPlan)
        original = first
        selection = first
        publish()
    }

    private fun selectionOf(plan: SavedPlan): Selection {
        val goal = plan.goalType.toChoice()
        val pace = if (goal == GoalChoice.MAINTAIN) GoalMath.defaultPace(GoalChoice.CUT) else abs(plan.rateKgPerWeek)
        return Selection(goal, pace, plan.targetWeightKg)
    }

    fun onEvent(event: EditGoalEvent) {
        val current = selection ?: return
        when (event) {
            is EditGoalEvent.GoalSelected -> {
                // Tapping the goal that is already selected must not throw away the chosen pace and target.
                val weight = profile?.weightKg ?: return
                if (event.goal != current.goal) {
                    selection =
                        Selection(event.goal, GoalMath.defaultPace(event.goal), defaultTarget(event.goal, weight))
                }
            }

            is EditGoalEvent.PaceSelected -> {
                selection = current.copy(pace = event.kgPerWeek)
            }

            is EditGoalEvent.TargetChanged -> {
                selection = current.copy(target = clampTarget(event.kg))
            }

            EditGoalEvent.Save -> {
                save()
                return
            }
        }
        publish()
    }

    private fun defaultTarget(goal: GoalChoice, weight: Double) =
        if (goal == GoalChoice.MAINTAIN) null else GoalMath.defaultTarget(goal, weight)

    private fun clampTarget(kg: Double) =
        ((kg * 2).roundToInt() / 2.0).coerceIn(GoalMath.MIN_TARGET_KG, GoalMath.MAX_TARGET_KG)

    private fun inputOf(
        profile: UserProfile,
        plan: SavedPlan,
        selection: Selection,
    ) = PaceRowInput(
        sex = profile.sex,
        ageYears = profile.ageOn(clock.today()),
        heightCm = profile.heightCm,
        weightKg = profile.weightKg,
        activity = profile.activity,
        macros = plan.macros,
        goal = selection.goal,
        targetKg = selection.target,
        currentPaceKgPerWeek = if (plan.goalType == GoalType.MAINTAIN) null else abs(plan.rateKgPerWeek),
        today = clock.today(),
    )

    private fun publish() {
        val profile = profile ?: return
        val plan = plan ?: return
        val chosen = selection ?: return
        val input = inputOf(profile, plan, chosen)
        val rows = PaceRowPreviews.of(input)
        val pace = GoalMath.effectivePace(chosen.goal, profile.weightKg, chosen.pace)
        val row = rows.firstOrNull { samePace(it.kgPerWeek, pace) }
        val kcal = if (chosen.goal == GoalChoice.MAINTAIN) PaceRowPreviews.maintainKcal(input) else row?.kcal
        mutableState.update {
            it.copy(
                loading = false,
                missing = false,
                goal = chosen.goal,
                paceKgPerWeek = pace,
                targetKg = chosen.target,
                weightKg = profile.weightKg,
                rows = if (chosen.goal == GoalChoice.MAINTAIN) emptyList() else rows,
                hint = hintOf(chosen, profile),
                note = noteOf(chosen, row, kcal),
                kcal = kcal,
                changed = chosen.goal != original?.goal || (chosen.goal != GoalChoice.MAINTAIN && differs(chosen)),
                error = null,
                about = AboutSummary(input.ageYears, profile.heightCm.roundToInt(), profile.activity),
            )
        }
    }

    private fun differs(chosen: Selection): Boolean {
        val first = original ?: return true
        return chosen.pace != first.pace || chosen.target != first.target
    }

    private fun hintOf(chosen: Selection, profile: UserProfile): TargetHint? {
        val target = chosen.target
        if (chosen.goal == GoalChoice.MAINTAIN || target == null) return null
        val diff = ((target - profile.weightKg) * TENTH).roundToInt() / TENTH
        val wrong = (chosen.goal == GoalChoice.CUT && diff >= 0.0) || (chosen.goal == GoalChoice.GAIN && diff <= 0.0)
        return if (wrong) {
            TargetHint.WrongSide(chosen.goal, profile.weightKg)
        } else {
            // No weigh-in date until progress logging (4.6): the date of the age is not it.
            TargetHint.Estimate(profile.weightKg, null, abs(diff))
        }
    }

    private fun noteOf(
        chosen: Selection,
        row: PaceRowPreview?,
        kcal: Int?,
    ): GoalNote? =
        when {
            chosen.goal == GoalChoice.MAINTAIN -> kcal?.let { GoalNote.Hold(it) }
            row == null -> null
            row.clamped -> GoalNote.FloorRaised(row.kcal, row.kgPerWeek, row.date, row.dateShowYear)
            chosen.goal == GoalChoice.GAIN && isFastGain(row.kgPerWeek) -> GoalNote.FastGain
            else -> null
        }

    private fun isFastGain(paceKgPerWeek: Double): Boolean {
        val weight = profile?.weightKg ?: return false
        return GoalMath.paceNote(GoalChoice.GAIN, weight, paceKgPerWeek).aggressive
    }

    @Suppress("ReturnCount") // guard clauses
    private fun save() {
        val current = state.value
        val chosen = selection ?: return
        val storedProfile = profile ?: return
        val storedPlan = plan ?: return
        if (!current.canSave) return
        val signed =
            when (chosen.goal) {
                GoalChoice.CUT -> -current.paceKgPerWeek
                GoalChoice.GAIN -> current.paceKgPerWeek
                GoalChoice.MAINTAIN -> 0.0
            }
        val input =
            PlanInput(
                sex = storedProfile.sex,
                ageYears = storedProfile.ageOn(clock.today()),
                heightCm = storedProfile.heightCm,
                weightKg = storedProfile.weightKg,
                activity = storedProfile.activity,
                rateKgPerWeek = signed,
                macros = storedPlan.macros,
                targetWeightKg = chosen.target,
                // The note under the paces told the user the pace is fast; saving is the acknowledgement.
                acknowledgeAggressivePace = true,
            )
        mutableState.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            when (val result = savePlan(input)) {
                is DomainResult.Success -> {
                    mutableState.update { it.copy(saving = false) }
                    effectChannel.trySend(EditGoalEffect.Close)
                }

                is DomainResult.Failure -> {
                    mutableState.update { it.copy(saving = false, error = errorOf(result)) }
                }
            }
        }
    }

    private fun errorOf(result: DomainResult.Failure): EditGoalError =
        if ((result.error as? DomainError.Invalid)?.field == PlanField.TARGET_WEIGHT) {
            EditGoalError.TARGET_WEIGHT
        } else {
            EditGoalError.FAILED
        }

    private fun GoalType.toChoice() =
        when (this) {
            GoalType.CUT -> GoalChoice.CUT
            GoalType.GAIN -> GoalChoice.GAIN
            GoalType.MAINTAIN -> GoalChoice.MAINTAIN
        }

    private companion object {
        const val TENTH = 10.0
    }
}

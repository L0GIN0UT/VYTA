package app.vyta.shared.presentation.onboarding

import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.goal.PaceRowInput
import app.vyta.shared.presentation.goal.PaceRowPreview
import app.vyta.shared.presentation.goal.PaceRowPreviews
import kotlinx.datetime.LocalDate

enum class OnboardingStep { ABOUT, UNDER18, ACTIVITY, GOAL, RESULT }

enum class GoalChoice { CUT, MAINTAIN, GAIN }

/** First run (no plan yet) or editing the goal over the main graph; the route decides, not a guess. */
enum class OnboardingFlowMode { FIRST_RUN, EDIT_GOAL }

/** The label of a pace chip; the UI turns it into "мягко" / "обычно" / "быстро". */
enum class PaceTag { SOFT, USUAL, FAST }

data class PaceOption(
    /** Magnitude in kg per week (always positive); the sign comes from the goal. */
    val kgPerWeek: Double,
    val tag: PaceTag,
)

/** The explanation under the pace chips: what the pace means in kcal and in share of body weight. */
data class PaceNote(
    val kgPerWeek: Double,
    val kcalPerDay: Int,
    val percentOfWeightPerWeek: Double,
    /** Beyond the calm limit of the goal: a gain pace that muscle cannot follow. Needs an acknowledgement. */
    val aggressive: Boolean,
    /** The fastest pace the app offers for a cut at this weight. */
    val atTopOfRange: Boolean,
)

/** Soft notes about the chosen target, never blocking. */
enum class BmiNote { TARGET_BELOW_RANGE, TARGET_ABOVE_RANGE }

sealed interface GoalHint {
    /** Cut needs a target below, gain above the current weight. */
    data class WrongSide(
        val goal: GoalChoice,
        val currentKg: Double,
    ) : GoalHint

    /** A cut is impossible: the weight is already at (or under) the lowest target the app accepts. */
    data class NoRoomToCut(
        val minTargetKg: Double,
    ) : GoalHint

    data class Estimate(
        val diffKg: Double,
        val date: LocalDate?,
        /** The date is further than about ten months away: show the year too. */
        val showYear: Boolean,
        val bmiNote: BmiNote?,
    ) : GoalHint
}

/** Why the Next / Calculate button of the current step is disabled. */
enum class StepBlock { SEX_REQUIRED, TARGET_WRONG_SIDE, PACE_UNCONFIRMED }

/** The calorie floor dialog: the requested norm is below what the app offers. */
data class FloorDialog(
    val requestedKcal: Int,
    val floorKcal: Int,
    /** The absolute minimum (from the goals config), for the "we do not offer less" sentence. */
    val hardMinKcal: Int,
    val goal: GoalChoice,
    /** Below the absolute minimum: the requested norm cannot be kept at all. */
    val hard: Boolean,
    /** The floor is the user's resting expenditure rather than the fixed 1 200 / 1 500. */
    val floorIsBmr: Boolean,
    val tdeeKcal: Int,
    /** Signed pace the user asked for, kg per week. */
    val requestedKgPerWeek: Double,
    /** Signed pace that the floor norm gives, kg per week; zero or positive when the floor is at or above TDEE. */
    val floorKgPerWeek: Double,
)

data class PlanPreview(
    val kcal: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val goal: GoalChoice,
    /** Signed requested pace, kg per week (0 for maintain). */
    val kgPerWeek: Double,
    /** The pace the final norm really gives (the calorie floor can change it); the date is based on this one. */
    val effectiveKgPerWeek: Double,
    val targetWeightKg: Double?,
    val goalDate: LocalDate?,
    val goalDateShowYear: Boolean,
    val diffKg: Double?,
    val bmrKcal: Double,
    val tdeeKcal: Double,
    val activity: ActivityLevel,
    val deltaKcal: Double,
    val warnings: List<PlanWarning>,
)

enum class SaveError { TARGET_WEIGHT, PACE_UNCONFIRMED, FAILED }

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.ABOUT,
    /** Editing the goal from the profile (an earlier plan exists) rather than the first run. */
    val editing: Boolean = false,
    val loading: Boolean = false,
    val sex: Sex? = null,
    val ageYears: Int = DEFAULT_AGE,
    val heightCm: Int = DEFAULT_HEIGHT,
    val weightKg: Double = DEFAULT_WEIGHT,
    val activity: ActivityLevel = ActivityLevel.LIGHT,
    val goal: GoalChoice = GoalChoice.CUT,
    val paceKgPerWeek: Double = DEFAULT_CUT_PACE,
    val targetOverrideKg: Double? = null,
    val paceAcknowledged: Boolean = false,
    val today: LocalDate? = null,
    val floorDialog: FloorDialog? = null,
    val preview: PlanPreview? = null,
    val saving: Boolean = false,
    val saveError: SaveError? = null,
) {
    /** Paces on offer for [goal] at the current weight; cut paces above 1 % of body weight per week are hidden. */
    val paceOptions: List<PaceOption>
        get() = GoalMath.paceOptions(goal, weightKg)

    /** The pace in force: the chosen one, or the nearest offered pace below it when the weight changed. */
    val effectivePace: Double
        get() = GoalMath.effectivePace(goal, weightKg, paceKgPerWeek)

    val targetWeightKg: Double?
        get() = if (goal == GoalChoice.MAINTAIN) null else targetOverrideKg ?: GoalMath.defaultTarget(goal, weightKg)

    val paceNote: PaceNote?
        get() = if (goal == GoalChoice.MAINTAIN) null else GoalMath.paceNote(goal, weightKg, effectivePace)

    val goalHint: GoalHint?
        get() = GoalMath.hint(this)

    /**
     * The paces on offer with the norm and the date each one leads to (docs/product-spec.md 3.1); empty for maintain
     * and while the sex is unknown.
     */
    val paceRows: List<PaceRowPreview>
        get() = rowInput()?.let(PaceRowPreviews::of).orEmpty()

    /** The norm of a "hold the weight" plan, for the button of that choice. */
    val maintainKcal: Int?
        get() = rowInput()?.let(PaceRowPreviews::maintainKcal)

    private fun rowInput(): PaceRowInput? {
        val chosen = sex ?: return null
        val day = today ?: return null
        return PaceRowInput(
            sex = chosen,
            ageYears = ageYears,
            heightCm = heightCm.toDouble(),
            weightKg = weightKg,
            activity = activity,
            macros = MacroSettings(),
            goal = goal,
            targetKg = targetWeightKg,
            currentPaceKgPerWeek = null,
            today = day,
        )
    }

    val aboutBlock: StepBlock?
        get() = if (sex == null) StepBlock.SEX_REQUIRED else null

    val goalBlock: StepBlock?
        get() =
            when {
                goalHint is GoalHint.WrongSide || goalHint is GoalHint.NoRoomToCut -> StepBlock.TARGET_WRONG_SIDE
                paceNote?.aggressive == true && !paceAcknowledged -> StepBlock.PACE_UNCONFIRMED
                else -> null
            }

    companion object {
        const val MIN_AGE = 18
        const val MAX_AGE = 100
        const val DEFAULT_AGE = 30
        const val DEFAULT_HEIGHT = 170
        const val DEFAULT_WEIGHT = 70.0
        const val DEFAULT_CUT_PACE = 0.5
    }
}

sealed interface OnboardingEvent {
    data class SexSelected(
        val sex: Sex,
    ) : OnboardingEvent

    data class AgeChanged(
        val years: Int,
    ) : OnboardingEvent

    data class HeightChanged(
        val cm: Int,
    ) : OnboardingEvent

    data class WeightChanged(
        val kg: Double,
    ) : OnboardingEvent

    data object AboutNext : OnboardingEvent

    data class ActivitySelected(
        val level: ActivityLevel,
    ) : OnboardingEvent

    data object ActivityNext : OnboardingEvent

    data class GoalSelected(
        val goal: GoalChoice,
    ) : OnboardingEvent

    data class PaceSelected(
        val kgPerWeek: Double,
    ) : OnboardingEvent

    data class TargetChanged(
        val kg: Double,
    ) : OnboardingEvent

    data class PaceAcknowledged(
        val value: Boolean,
    ) : OnboardingEvent

    data object Calculate : OnboardingEvent

    /** In the floor dialog: take the floor norm. */
    data object FloorChoose : OnboardingEvent

    /** In the floor dialog: keep the requested lower norm (not offered below the absolute minimum). */
    data object FloorKeep : OnboardingEvent

    /** In the floor dialog: "Изменить темп". */
    data object FloorDismiss : OnboardingEvent

    data object StartDiary : OnboardingEvent

    data object Back : OnboardingEvent

    /** From the under-18 screen: back to the welcome screen (signs out). */
    data object ToStart : OnboardingEvent
}

sealed interface OnboardingEffect {
    /** Leave the flow: the goal was edited, or the user backed out of the first step while editing. */
    data object Close : OnboardingEffect
}

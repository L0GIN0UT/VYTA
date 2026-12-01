package app.vyta.shared.weight

import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.PlanWarning
import kotlinx.datetime.LocalDate

/** Why the proposal differs from what the raw measurement would give; the UI maps these to calm one-line texts. */
enum class NormReason {
    /** The weekly change limit (+-150 kcal) held the TDEE back. */
    WEEKLY_CHANGE_LIMITED,

    /** The safety range [BMR x 1.1, BMR x 2.5] held the TDEE back. */
    BMR_RANGE_LIMITED,

    /** The safety range beat the weekly limit (a stale previous TDEE): the user must confirm explicitly. */
    BMR_BOUND_OVERRODE_WEEKLY_LIMIT,

    /** The calorie floor changed the target (see [NormSuggestion.warnings]). */
    CALORIE_FLOOR,

    /** The target moves by more than the weekly limit. */
    LARGE_TARGET_CHANGE,
}

/**
 * A proposed new daily norm. It is only a proposal: nothing changes until the user accepts it
 * ([AcceptNormSuggestion]), which saves a new goal plan valid from [effectiveFrom].
 */
data class NormSuggestion(
    val basedOnPlanId: String,
    /** `updatedAt` of the plan the proposal was computed against; an edited plan makes the proposal stale. */
    val basedOnPlanUpdatedAt: Long,
    /** `updatedAt` of the profile at calculation time; a profile that changed since (e.g. pulled) makes it stale. */
    val basedOnProfileUpdatedAt: Long,
    val effectiveFrom: LocalDate,
    val previousKcal: Int,
    val proposedKcal: Int,
    /** Macro grams of the proposed norm: the plan's per-kg settings times the trend weight (rounded to 0.1 kg). */
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val tdeeNew: Double,
    val tdeeObserved: Double,
    /** BMR recomputed from [trendWeightKg] and the current age. */
    val bmr: Double,
    val trendWeightKg: Double,
    val windowStart: LocalDate,
    val windowEnd: LocalDate,
    val reasons: List<NormReason>,
    /**
     * Calorie-floor warnings, [PlanWarning.CarbsNegative] (protein and fat alone exceed the norm) and
     * [PlanWarning.RateTooAggressive] (the plan's pace is above the safe share of the trend weight). Any warning
     * makes [requiresConfirmation] true.
     */
    val warnings: List<PlanWarning>,
    /** True when auto-accept must stay off for this proposal (floor hit, BMR bound beat the limit, big move). */
    val requiresConfirmation: Boolean,
    /** Evidence of the window for the "why" line and "Подробнее": see [app.vyta.shared.goals.TdeeResult.Updated]. */
    val avgIntakeKcal: Double,
    val trendStartKg: Double,
    val trendEndKg: Double,
    val completeDays: Int,
    val weighInsInWindow: Int,
    /** The target the data calls for before any floor, rounded to 10 kcal: `tdeeNew + dailyDeltaKcal`. */
    val calculatedKcal: Int,
    /** The daily kcal change of the plan's pace (negative for a cut); `calculatedKcal` is `tdeeNew` plus this. */
    val dailyDeltaKcal: Double,
    /** Days between the first and last in-window weigh-in: what the observed expenditure divides the change by. */
    val trendSpanDays: Int,
    /** What "Подробнее" shows: the expenditure before the check, the smoothed one, and the plan's pace. */
    val tdeePrevious: Double,
    val tdeeSmoothed: Double,
    val rateKgPerWeek: Double,
    /** The calorie floor of this user (sex and BMR), shown among the limits even when it did not apply. */
    val floorKcal: Int,
    /** Set only when the calorie floor raised the target: what the data really calls for, to be chosen explicitly. */
    val belowFloor: BelowFloorOption? = null,
)

/**
 * The calculated norm under the calorie floor, offered only through an explicit confirmation (ADR-0015).
 * [kcal] is never below the absolute minimum (`GoalsConfig.hardMinKcal`). The macro grams are those of [kcal], computed
 * by the same split as the proposal, so accepting it saves exactly what the confirmation sheet showed.
 */
data class BelowFloorOption(
    val kcal: Int,
    /** The floor the proposal was raised to (the safe choice). */
    val floorKcal: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    /** True when [kcal] is the absolute minimum because the calculated value was lower still. */
    val atHardMin: Boolean = false,
    /** The same warnings a proposal carries: protein and fat may already exceed this norm (carbs would be 0). */
    val warnings: List<PlanWarning> = emptyList(),
)

/** What the weekly check found; [Proposal] is the only state that asks the user for a decision. */
sealed interface NormSuggestionState {
    /** No profile or plan yet (onboarding not finished). */
    data object NoPlan : NormSuggestionState

    /** The norm was set or reviewed less than a week ago; the next check is on [dueOn]. */
    data class NotDue(
        val dueOn: LocalDate,
    ) : NormSuggestionState

    /** Not enough data in the window: the norm stays, the user sees [reason]. */
    data class Insufficient(
        val reason: InsufficientReason,
    ) : NormSuggestionState

    /** The data gives the current target again (to the nearest 10 kcal): nothing to ask. [checkedOn] is today. */
    data class Unchanged(
        val currentKcal: Int,
        val checkedOn: LocalDate,
    ) : NormSuggestionState

    /** The inputs were out of range (cannot happen with validated data); nothing is proposed. */
    data object Invalid : NormSuggestionState

    data class Proposal(
        val suggestion: NormSuggestion,
    ) : NormSuggestionState
}

package app.vyta.shared.goals

import kotlinx.datetime.LocalDate
import kotlinx.datetime.yearsUntil

/**
 * The body data a plan was calculated from. No birth date is stored: [ageYears] is the age on
 * [ageRecordedOn]; use [ageOn] for the age on any later day.
 */
data class UserProfile(
    val sex: Sex,
    val ageYears: Int,
    val ageRecordedOn: LocalDate,
    val heightCm: Double,
    /** Weight at the time of the calculation, not a live weight (weight tracking is a separate slice). */
    val weightKg: Double,
    val activity: ActivityLevel,
    val updatedAt: Long,
) {
    /** Stored age plus the full years elapsed since it was recorded; never younger than the stored age. */
    fun ageOn(today: LocalDate): Int = ageYears + maxOf(0, ageRecordedOn.yearsUntil(today))
}

/** One entry of the plan history: the calculator output plus the inputs needed to show and re-edit it. */
data class SavedPlan(
    val id: String,
    val validFrom: LocalDate,
    val goalType: GoalType,
    /** The pace the user asked for. */
    val rateKgPerWeek: Double,
    /** The pace the final kcal target really gives; differs when the calorie floor raised the target. */
    val effectiveRateKgPerWeek: Double,
    val macros: MacroSettings,
    val bmr: Double,
    val tdee: Double,
    val kcalTarget: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val belowFloorConfirmed: Boolean,
    /** Null for maintain or when the user did not set one. */
    val targetWeightKg: Double?,
    val createdAt: Long,
    val updatedAt: Long,
) {
    /**
     * Estimated date of reaching [targetWeightKg] from [currentKg], from the EFFECTIVE pace, not the requested one:
     * a target raised by the calorie floor would otherwise promise a date that is not achievable. Null without a
     * target or when the effective pace does not lead to it.
     */
    fun expectedGoalDate(currentKg: Double, today: LocalDate): LocalDate? =
        targetWeightKg?.let { ExpectedGoalDate(currentKg, it, effectiveRateKgPerWeek, today) }
}

/** Everything the onboarding collects; [ageYears] is the age today. */
data class PlanInput(
    val sex: Sex,
    val ageYears: Int,
    val heightCm: Double,
    val weightKg: Double,
    val activity: ActivityLevel,
    val rateKgPerWeek: Double,
    val macros: MacroSettings = MacroSettings(),
    val allowBelowFloor: Boolean = false,
    val targetWeightKg: Double? = null,
    /**
     * The user saw the pace warning ([PlanWarning.RateTooAggressive]) and chose to go on. Without it such a plan
     * is refused with [PlanField.PACE_UNCONFIRMED], like [allowBelowFloor] for the calorie floor.
     */
    val acknowledgeAggressivePace: Boolean = false,
)

data class SavePlanResult(
    val plan: SavedPlan,
    val warnings: List<PlanWarning>,
)

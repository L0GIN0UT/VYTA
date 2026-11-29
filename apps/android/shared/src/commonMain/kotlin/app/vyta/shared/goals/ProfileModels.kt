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
    val rateKgPerWeek: Double,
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
)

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
)

data class SavePlanResult(
    val plan: SavedPlan,
    val warnings: List<PlanWarning>,
)

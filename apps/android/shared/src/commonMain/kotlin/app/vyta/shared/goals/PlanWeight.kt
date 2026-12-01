package app.vyta.shared.goals

import kotlinx.datetime.LocalDate

/**
 * The weight a plan was calculated with and the day it applies from. The profile keeps one weight, rewritten with
 * every saved plan (onboarding, an edit, an accepted proposal), so it always belongs to the plan in force and
 * [recordedOn] is that plan's `validFrom` (not the profile's age date, which says nothing about the weight).
 */
data class PlanWeight(
    val weightKg: Double,
    val recordedOn: LocalDate,
)

/** The one place that pairs a profile weight with its date; null until both a profile and a plan exist. */
fun planWeightOf(
    profile: UserProfile?,
    plan: SavedPlan?,
    history: List<SavedPlan> = emptyList(),
): PlanWeight? = if (profile == null || plan == null) null else PlanWeight(profile.weightKg, weightDate(plan, history))

/**
 * The day the weight was taken for the plan in force. Normally the day the plan starts; but a plan restored by an undo
 * is a copy of the previous one saved under today's date, and the weight in the profile is still the old one. Plans of
 * the same calculation (identical BMR, TDEE, target, macros and pace) share one weight, so the date is the start of the
 * earliest plan in the unbroken run of such plans.
 */
private fun weightDate(plan: SavedPlan, history: List<SavedPlan>): LocalDate {
    val earlier = history.filter { it.validFrom < plan.validFrom }.sortedByDescending { it.validFrom }
    var date = plan.validFrom
    for (candidate in earlier) {
        if (!candidate.sameCalculation(plan)) break
        date = candidate.validFrom
    }
    return date
}

private fun SavedPlan.sameCalculation(other: SavedPlan): Boolean =
    bmr == other.bmr &&
        tdee == other.tdee &&
        kcalTarget == other.kcalTarget &&
        proteinG == other.proteinG &&
        fatG == other.fatG &&
        carbG == other.carbG &&
        rateKgPerWeek == other.rateKgPerWeek &&
        effectiveRateKgPerWeek == other.effectiveRateKgPerWeek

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
fun planWeightOf(profile: UserProfile?, plan: SavedPlan?): PlanWeight? =
    if (profile == null || plan == null) null else PlanWeight(profile.weightKg, plan.validFrom)

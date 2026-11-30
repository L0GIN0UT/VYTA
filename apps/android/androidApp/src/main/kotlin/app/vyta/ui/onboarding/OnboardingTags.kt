package app.vyta.ui.onboarding

import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.presentation.onboarding.GoalChoice

/** Test tags of the onboarding screens. */
object OnboardingTags {
    const val SEX_MALE = "sex_male"
    const val SEX_FEMALE = "sex_female"
    const val AGE = "age_stepper"
    const val ABOUT_NEXT = "about_next"
    const val ABOUT_ADULTS_ONLY = "about_adults_only"
    const val UNDER18_CHANGE_AGE = "under18_change_age"
    const val UNDER18_TO_START = "under18_to_start"
    const val ACTIVITY_NEXT = "activity_next"
    const val GOAL_CALCULATE = "goal_calculate"
    const val GOAL_TARGET = "goal_target"
    const val PACE_ACK = "pace_ack"
    const val PLAN_KCAL = "plan_kcal"
    const val PLAN_START = "plan_start"
    const val PLAN_SAVE_ERROR = "plan_save_error"
    const val PLAN_HOW = "plan_how"
    const val FLOOR_CHOOSE = "floor_choose"
    const val FLOOR_KEEP = "floor_keep"
    const val FLOOR_CHANGE_PACE = "floor_change_pace"

    fun activity(level: ActivityLevel) = "activity_${level.name.lowercase()}"

    fun goal(goal: GoalChoice) = "goal_${goal.name.lowercase()}"

    fun pace(kgPerWeek: Double) = "pace_$kgPerWeek"
}

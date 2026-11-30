package app.vyta.shared.goals

import kotlinx.datetime.LocalDate

/**
 * Bounds of the synced profile and plan rows. They mirror the server (`backend/app/models/goals.py`) and the local
 * CHECKs in Profile.sq: the server must never be stricter than what this client can produce, and a pulled row that
 * violates them is skipped instead of crashing the page transaction. They are plausibility caps, not nutrition
 * advice, and each is derived from the largest legal body (300 kg, 230 cm, male, age 18 -> BMR 4352.5 kcal).
 */
internal object GoalsLimits {
    const val MAX_RATE_KG_WEEK = 1.0
    const val MIN_RATE_KG_WEEK = -1.5
    const val MAX_ABS_EFFECTIVE_RATE_KG_WEEK = 3.0
    const val MAX_G_PER_KG = 5.0
    const val MAX_BMR = 5000.0

    /** The adaptive TDEE is at most 2.5 x BMR (docs/product-spec.md 3.1): 2.5 x 4352.5 = 10881.25. */
    const val MAX_TDEE = 12_000.0
    const val MIN_KCAL_TARGET = 1000

    /**
     * [MAX_TDEE] plus the largest daily surplus of a gain plan: 12000 + 1.0 kg/week x 7700 / 7 = 13100, rounded up
     * to 13500 (3 % headroom for the rounding of targets to 10 kcal and for a faster pace in a later version).
     */
    const val MAX_KCAL_TARGET = 13_500
    const val MAX_MACRO_G = 2000

    /** Calendar dates before this are implausible; the server also has an upper bound (today + 2 days). */
    val MIN_DATE: LocalDate = LocalDate(2000, 1, 1)
}

private val SEXES = setOf("male", "female")
private val ACTIVITIES = setOf("sedentary", "light", "moderate", "high", "very_high")
private val GOAL_TYPES = setOf("cut", "maintain", "gain")
private val DATE_SHAPE = Regex("""\d{4}-\d{2}-\d{2}""")
private val CANONICAL_UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

private fun validDate(date: String): Boolean =
    DATE_SHAPE.matches(date) &&
        runCatching { LocalDate.parse(date) }.getOrNull()?.let { it >= GoalsLimits.MIN_DATE } == true

private fun Double.positiveAtMost(max: Double) = isFinite() && this > 0.0 && this <= max

internal fun ProfilePayload.isWithinBounds(): Boolean =
    sex in SEXES &&
        ageYears in BodyProfile.MIN_AGE_YEARS..BodyProfile.MAX_AGE_YEARS &&
        validDate(ageRecordedOn) &&
        heightCm.isInRange(BodyProfile.MIN_HEIGHT_CM, BodyProfile.MAX_HEIGHT_CM) &&
        weightKg.isInRange(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG) &&
        activity in ACTIVITIES

internal fun GoalPlanPayload.isWithinBounds(): Boolean =
    identityAndPaceWithinBounds() && nutritionWithinBounds() && targetWeightWithinBounds() && updatedAt >= createdAt

private fun GoalPlanPayload.identityAndPaceWithinBounds(): Boolean =
    CANONICAL_UUID.matches(id) &&
        validDate(validFrom) &&
        goalType in GOAL_TYPES &&
        rateKgWeek.isInRange(GoalsLimits.MIN_RATE_KG_WEEK, GoalsLimits.MAX_RATE_KG_WEEK) &&
        goalTypeMatchesRate() &&
        effectiveRateKgWeek.isInRange(
            -GoalsLimits.MAX_ABS_EFFECTIVE_RATE_KG_WEEK,
            GoalsLimits.MAX_ABS_EFFECTIVE_RATE_KG_WEEK,
        )

private fun GoalPlanPayload.nutritionWithinBounds(): Boolean =
    proteinGKg.positiveAtMost(GoalsLimits.MAX_G_PER_KG) &&
        fatGKg.positiveAtMost(GoalsLimits.MAX_G_PER_KG) &&
        bmr.positiveAtMost(GoalsLimits.MAX_BMR) &&
        tdee.positiveAtMost(GoalsLimits.MAX_TDEE) &&
        kcalTarget in GoalsLimits.MIN_KCAL_TARGET..GoalsLimits.MAX_KCAL_TARGET &&
        listOf(proteinG, fatG, carbG).all { it in 0..GoalsLimits.MAX_MACRO_G }

private fun GoalPlanPayload.goalTypeMatchesRate(): Boolean =
    when (goalType) {
        "cut" -> rateKgWeek < 0.0
        "gain" -> rateKgWeek > 0.0
        else -> rateKgWeek == 0.0
    }

/** A maintain plan has no target weight; otherwise it is null or within the body-weight bounds. */
private fun GoalPlanPayload.targetWeightWithinBounds(): Boolean =
    when {
        targetWeightKg == null -> true
        goalType == "maintain" -> false
        else -> targetWeightKg.isInRange(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG)
    }

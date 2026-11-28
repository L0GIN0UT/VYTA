package app.vyta.shared.goals

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@Suppress("MagicNumber")
object Bmr {
    /** Mifflin-St Jeor: 10*kg + 6.25*cm - 5*age + (5 male | -161 female). Unrounded. */
    fun mifflinStJeor(
        sex: Sex,
        ageYears: Int,
        heightCm: Double,
        weightKg: Double,
    ): Double {
        val base = 10.0 * weightKg + 6.25 * heightCm - 5.0 * ageYears
        return base + if (sex == Sex.MALE) 5.0 else -161.0
    }

    fun of(profile: BodyProfile): Double =
        mifflinStJeor(profile.sex, profile.ageYears, profile.heightCm, profile.weightKg)
}

object Tdee {
    /** TDEE0 = BMR * activity multiplier. Unrounded. */
    fun initial(bmr: Double, activity: ActivityLevel): Double = bmr * activity.multiplier
}

sealed interface PlanWarning {
    /** |rate| exceeds the recommended share of body weight per week (warning, not a ban). */
    data class RateTooAggressive(
        val ratePercentPerWeek: Double,
        val limitPercentPerWeek: Double,
    ) : PlanWarning

    /** Requested target was below the floor; [clamped] tells whether it was raised to [floorKcal]. */
    data class BelowFloor(
        val requestedKcal: Int,
        val floorKcal: Int,
        val clamped: Boolean,
    ) : PlanWarning

    /** Protein and fat alone exceed the calorie target; carbs are set to 0. */
    data class CarbsNegative(
        val shortfallKcal: Int,
    ) : PlanWarning
}

data class Plan(
    val goalType: GoalType,
    val bmr: Double,
    val tdee: Double,
    val dailyDeltaKcal: Double,
    val kcalTarget: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val warnings: List<PlanWarning>,
)

/** Outcome of [PlanCalculator.initialPlan]: never throws on bad input. */
sealed interface PlanResult {
    data class Success(
        val plan: Plan,
    ) : PlanResult

    /** Valid input that the app deliberately does not serve (e.g. under 18). */
    data class Unsupported(
        val reason: UnsupportedReason,
    ) : PlanResult

    data class Invalid(
        val error: InputError,
    ) : PlanResult
}

/** Result of applying the calorie floor and display rounding to a raw (unrounded) target. */
internal data class TargetDecision(
    val targetKcal: Int,
    val warning: PlanWarning.BelowFloor?,
)

/**
 * Floor policy shared by the initial plan and the adaptive proposal. [floorKcal] is already rounded UP to
 * 10. If round(raw) is below it, the target becomes the floor (and a `BelowFloor(clamped = true)` warning is
 * raised) unless [allowBelowFloor], in which case the raw target is kept (nearest 10) and the warning has
 * `clamped = false`. Otherwise the target is raw rounded to the nearest 10 (ties up).
 */
internal fun decideTarget(
    rawKcal: Double,
    floorKcal: Int,
    allowBelowFloor: Boolean,
): TargetDecision {
    val rawInt = rawKcal.roundToInt()
    if (rawInt >= floorKcal) return TargetDecision(KcalRounding.toNearestTen(rawKcal), null)
    val clamped = !allowBelowFloor
    return TargetDecision(
        targetKcal = if (clamped) floorKcal else KcalRounding.toNearestTen(rawKcal),
        warning = PlanWarning.BelowFloor(requestedKcal = rawInt, floorKcal = floorKcal, clamped = clamped),
    )
}

/**
 * Rounding policy: BMR, TDEE and delta stay unrounded in the result. The floor is rounded UP to the next
 * 10 kcal and the final kcal target to the nearest 10 (ties up) AFTER the floor check, so a target is never
 * below max(BMR, 1200/1500). Macro grams are computed from the rounded target and unrounded protein/fat,
 * then each is rounded to the nearest gram (ties up).
 */
object PlanCalculator {
    @Suppress("LongParameterList", "ReturnCount")
    fun initialPlan(
        profile: BodyProfile,
        activity: ActivityLevel,
        rateKgPerWeek: Double,
        macros: MacroSettings = MacroSettings(),
        allowBelowFloor: Boolean = false,
        config: GoalsConfig = GoalsConfig(),
    ): PlanResult {
        profile.validate()?.let { return it }
        if (!rateKgPerWeek.isFinite()) return PlanResult.Invalid(InputError.RATE)
        if (!macros.isValid) return PlanResult.Invalid(InputError.MACROS)

        val bmr = Bmr.of(profile)
        val tdee = Tdee.initial(bmr, activity)
        val delta = config.dailyDelta(rateKgPerWeek)
        val warnings = mutableListOf<PlanWarning>()

        rateWarning(profile.weightKg, rateKgPerWeek, config)?.let(warnings::add)

        val decision = decideTarget(tdee + delta, config.displayFloorKcal(profile.sex, bmr), allowBelowFloor)
        decision.warning?.let(warnings::add)
        val target = decision.targetKcal

        val protein = macros.proteinGPerKg * profile.weightKg
        val fat = macros.fatGPerKg * profile.weightKg
        val carbKcal = target - protein * config.kcalPerGramProtein - fat * config.kcalPerGramFat
        val carbs = carbKcal / config.kcalPerGramCarb
        if (carbs < 0.0) warnings += PlanWarning.CarbsNegative(shortfallKcal = (-carbKcal).roundToInt())

        return PlanResult.Success(
            Plan(
                goalType = GoalType.fromRate(rateKgPerWeek),
                bmr = bmr,
                tdee = tdee,
                dailyDeltaKcal = delta,
                kcalTarget = target,
                proteinG = protein.roundToInt(),
                fatG = fat.roundToInt(),
                carbG = maxOf(0.0, carbs).roundToInt(),
                warnings = warnings,
            ),
        )
    }

    private fun rateWarning(
        weightKg: Double,
        rate: Double,
        config: GoalsConfig,
    ): PlanWarning? {
        val percent = abs(rate) / weightKg * PERCENT
        val limit = if (rate < 0.0) config.maxCutPercentPerWeek else config.maxGainPercentPerWeek
        val exceeds = rate != 0.0 && percent > limit && differsMaterially(percent, limit)
        return if (exceeds) PlanWarning.RateTooAggressive(percent, limit) else null
    }

    /**
     * Whole days to reach [targetKg] from [currentKg] at [rateKgPerWeek] (rounded up to full days),
     * 0 if already there, or null if the rate is zero or points away from the target.
     */
    fun daysToGoal(
        currentKg: Double,
        targetKg: Double,
        rateKgPerWeek: Double,
    ): Int? {
        if (!currentKg.isFinite() || !targetKg.isFinite() || !rateKgPerWeek.isFinite()) return null
        val diff = targetKg - currentKg
        return when {
            diff == 0.0 -> 0
            rateKgPerWeek == 0.0 || (diff < 0.0) != (rateKgPerWeek < 0.0) -> null
            else -> ceil(abs(diff) / abs(rateKgPerWeek) * DAYS_PER_WEEK - ROUNDING_GUARD).toInt()
        }
    }

    private const val PERCENT = 100.0
    private const val DAYS_PER_WEEK = 7.0
    private const val ROUNDING_GUARD = 1e-9
}

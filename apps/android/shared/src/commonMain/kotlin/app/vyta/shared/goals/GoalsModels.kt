package app.vyta.shared.goals

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Biological sex used by the Mifflin-St Jeor formula and the calorie floor. */
enum class Sex { MALE, FEMALE }

/** Activity level; [multiplier] scales BMR into the initial TDEE. Display names live in the UI layer. */
@Suppress("MagicNumber")
enum class ActivityLevel(
    val multiplier: Double,
) {
    SEDENTARY(1.2),
    LIGHT(1.375),
    MODERATE(1.55),
    HIGH(1.725),
    VERY_HIGH(1.9),
}

/** Goal direction, derived from the weekly rate of weight change. */
enum class GoalType {
    CUT,
    MAINTAIN,
    GAIN,
    ;

    companion object {
        fun fromRate(rateKgPerWeek: Double): GoalType =
            when {
                rateKgPerWeek < 0.0 -> CUT
                rateKgPerWeek > 0.0 -> GAIN
                else -> MAINTAIN
            }
    }
}

/** Calendar date without any platform dependency. */
data class CalendarDate(
    val year: Int,
    val month: Int,
    val day: Int,
) {
    init {
        require(month in 1..MONTHS) { "month out of range: $month" }
        require(day in 1..MAX_DAY) { "day out of range: $day" }
    }

    /** Full years elapsed from this date to [today]. */
    fun yearsUntil(today: CalendarDate): Int {
        val beforeBirthday = today.month < month || (today.month == month && today.day < day)
        return today.year - year - if (beforeBirthday) 1 else 0
    }

    private companion object {
        const val MONTHS = 12
        const val MAX_DAY = 31
    }
}

data class BodyProfile(
    val sex: Sex,
    val ageYears: Int,
    val heightCm: Double,
    val weightKg: Double,
) {
    /** Returns the first violated bound, or null. Plain data holder: validation never throws. */
    fun validate(): PlanResult? =
        when {
            ageYears < MIN_AGE_YEARS -> PlanResult.Unsupported(UnsupportedReason.MINOR)
            ageYears > MAX_AGE_YEARS -> PlanResult.Invalid(InputError.AGE)
            !heightCm.isInRange(MIN_HEIGHT_CM, MAX_HEIGHT_CM) -> PlanResult.Invalid(InputError.HEIGHT)
            !weightKg.isInRange(MIN_WEIGHT_KG, MAX_WEIGHT_KG) -> PlanResult.Invalid(InputError.WEIGHT)
            else -> null
        }

    companion object {
        const val MIN_AGE_YEARS = 18
        const val MAX_AGE_YEARS = 100
        const val MIN_HEIGHT_CM = 120.0
        const val MAX_HEIGHT_CM = 230.0
        const val MIN_WEIGHT_KG = 30.0
        const val MAX_WEIGHT_KG = 300.0

        /** Not used by the app (age is stored as age plus the date it was recorded); kept for tests and tools. */
        fun fromBirthDate(
            sex: Sex,
            birthDate: CalendarDate,
            today: CalendarDate,
            heightCm: Double,
            weightKg: Double,
        ): BodyProfile = BodyProfile(sex, birthDate.yearsUntil(today), heightCm, weightKg)
    }
}

/** Macro targets per kg of body weight. Carbohydrates are the calorie remainder. */
data class MacroSettings(
    val proteinGPerKg: Double = DEFAULT_PROTEIN,
    val fatGPerKg: Double = DEFAULT_FAT,
) {
    /** False for out-of-range or non-finite values (NaN-safe). */
    val isValid: Boolean
        get() =
            proteinGPerKg.isInRange(MIN_PROTEIN, MAX_PROTEIN) &&
                fatGPerKg.isInRange(MIN_FAT, GoalsLimits.MAX_G_PER_KG)

    companion object {
        const val DEFAULT_PROTEIN = 1.8
        const val MIN_PROTEIN = 1.2
        const val MAX_PROTEIN = 2.4
        const val DEFAULT_FAT = 0.8
        const val MIN_FAT = 0.6
    }
}

/** All tunable coefficients of the goals domain (spec 3.1). */
@Suppress("LongParameterList")
data class GoalsConfig(
    /** ~7 700 kcal ~ 1 kg of body mass: an approximation (Wishnofsky 1958), docs/product-spec.md 3.1. */
    val kcalPerKg: Double = 7700.0,
    val daysPerWeek: Double = 7.0,
    val maxCutPercentPerWeek: Double = 1.0,
    val maxGainPercentPerWeek: Double = 0.5,
    val floorKcalFemale: Double = 1200.0,
    val floorKcalMale: Double = 1500.0,
    val kcalPerGramProtein: Double = 4.0,
    val kcalPerGramFat: Double = 9.0,
    val kcalPerGramCarb: Double = 4.0,
    val trendAlpha: Double = 0.1,
    val windowDays: Int = 14,
    val minWindowDays: Int = 10,
    val minWeighIns: Int = 4,
    val minCompleteDays: Int = 10,
    val completeDayMinKcal: Double = 1200.0,
    val previousTdeeWeight: Double = 0.7,
    val maxWeeklyChangeKcal: Double = 150.0,
    val tdeeMinBmrMultiplier: Double = 1.1,
    val tdeeMaxBmrMultiplier: Double = 2.5,
    /**
     * The trend needs about 1/alpha = 10 days of history before the first in-window weigh-in, otherwise the EMA is
     * still pulled towards its first value and the observed TDEE is biased (ADR-0015 D3).
     */
    val trendWarmUpDays: Int = 10,
    /** First and last in-window weigh-in must be at least this far apart: a short span amplifies scale noise. */
    val minWeighInSpanDays: Int = 7,
    val hardMinKcal: Int = 1000,
    /** Hard bound of the requested pace (kg/week); beyond it a plan is refused. The 1 % and 0.5 % limits only warn. */
    val maxCutKgPerWeek: Double = 1.5,
    val maxGainKgPerWeek: Double = 1.0,
) {
    init {
        require(kcalPerKg > 0.0 && daysPerWeek > 0.0) { "kcalPerKg and daysPerWeek must be positive" }
        require(minWeighIns >= MIN_WEIGH_INS_LOWER_BOUND) { "minWeighIns must be >= $MIN_WEIGH_INS_LOWER_BOUND" }
        require(trendAlpha > 0.0 && trendAlpha <= 1.0) { "trendAlpha must be in (0, 1]" }
        require(minWindowDays >= MIN_WEIGH_INS_LOWER_BOUND) { "minWindowDays must be >= 2" }
        require(windowDays >= minWindowDays) { "windowDays must be >= minWindowDays" }
        require(previousTdeeWeight in 0.0..1.0) { "previousTdeeWeight must be in 0..1" }
        require(maxWeeklyChangeKcal > 0.0) { "maxWeeklyChangeKcal must be positive" }
        require(tdeeMinBmrMultiplier > 0.0 && tdeeMinBmrMultiplier <= tdeeMaxBmrMultiplier) {
            "BMR multipliers must satisfy 0 < min <= max"
        }
        require(hardMinKcal > 0) { "hardMinKcal must be positive" }
        require(
            trendWarmUpDays >= 0 && minWeighInSpanDays >= 1,
        ) { "warm-up and span days must be non-negative / positive" }
        require(minCompleteDays >= 1) { "minCompleteDays must be >= 1" }
        require(maxCutKgPerWeek > 0.0 && maxGainKgPerWeek > 0.0) { "pace bounds must be positive" }
    }

    /** Daily kcal delta for a weekly rate: r * 7700 / 7. Negative for a cut. */
    fun dailyDelta(rateKgPerWeek: Double): Double = rateKgPerWeek * kcalPerKg / daysPerWeek

    fun floorKcal(sex: Sex, bmr: Double): Double = maxOf(bmr, if (sex == Sex.FEMALE) floorKcalFemale else floorKcalMale)

    /** Floor for displayed targets: [floorKcal] rounded UP to the next 10 kcal. */
    fun displayFloorKcal(sex: Sex, bmr: Double): Int = KcalRounding.ceilToTen(floorKcal(sex, bmr))

    private companion object {
        const val MIN_WEIGH_INS_LOWER_BOUND = 2
    }
}

/** Display rounding of kcal targets (applied once, at the very end, after the floor check). */
object KcalRounding {
    private const val STEP = 10.0

    /** Nearest 10 kcal, ties rounded up (2155 -> 2160). */
    fun toNearestTen(value: Double): Int = (floor(value / STEP + HALF) * STEP).toInt()

    /** Next multiple of 10 at or above [value] (1330.25 -> 1340). */
    fun ceilToTen(value: Double): Int = (ceil(value / STEP) * STEP).toInt()

    private const val HALF = 0.5
}

/** Why an input was rejected (typed, never an exception). */
enum class InputError { AGE, HEIGHT, WEIGHT, RATE, MACROS, BMR, PREVIOUS_TDEE, WEIGH_IN, INTAKE }

enum class UnsupportedReason { MINOR }

internal fun Double.isInRange(min: Double, max: Double): Boolean = isFinite() && this >= min && this <= max

internal fun differsMaterially(a: Double, b: Double): Boolean = abs(a - b) > EPSILON

private const val EPSILON = 1e-9

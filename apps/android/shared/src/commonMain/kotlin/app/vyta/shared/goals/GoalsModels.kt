package app.vyta.shared.goals

import kotlin.math.abs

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
    init {
        require(ageYears > 0) { "ageYears must be positive" }
        require(heightCm > 0.0) { "heightCm must be positive" }
        require(weightKg > 0.0) { "weightKg must be positive" }
    }

    companion object {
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
    init {
        require(proteinGPerKg in MIN_PROTEIN..MAX_PROTEIN) { "protein must be in $MIN_PROTEIN..$MAX_PROTEIN g/kg" }
        require(fatGPerKg >= MIN_FAT) { "fat must be >= $MIN_FAT g/kg" }
    }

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
) {
    /** Daily kcal delta for a weekly rate: r * 7700 / 7. Negative for a cut. */
    fun dailyDelta(rateKgPerWeek: Double): Double = rateKgPerWeek * kcalPerKg / daysPerWeek

    fun floorKcal(sex: Sex, bmr: Double): Double = maxOf(bmr, if (sex == Sex.FEMALE) floorKcalFemale else floorKcalMale)
}

internal fun differsMaterially(a: Double, b: Double): Boolean = abs(a - b) > EPSILON

private const val EPSILON = 1e-9

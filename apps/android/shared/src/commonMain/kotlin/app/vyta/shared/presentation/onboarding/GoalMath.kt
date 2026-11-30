package app.vyta.shared.presentation.onboarding

import app.vyta.shared.goals.ExpectedGoalDate
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.presentation.goal.samePace
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure rules of the goal step: which paces are offered, the default target and the estimate under it. */
internal object GoalMath {
    private val config = GoalsConfig()
    private val cutPaces = listOf(0.25 to PaceTag.SOFT, 0.5 to PaceTag.USUAL, 0.75 to PaceTag.FAST)
    private val gainPaces = listOf(0.25 to PaceTag.SOFT, 0.5 to PaceTag.FAST)

    /** Floating-point slack so exactly 1 % (0.75 kg at 75 kg) counts as allowed. */
    private const val EPSILON = 1e-9
    private const val PERCENT = 100.0
    private const val KCAL_STEP = 5.0
    private const val HALF_KG = 2.0
    private const val CUT_TARGET_FACTOR = 0.92
    private const val GAIN_TARGET_FACTOR = 1.05
    const val MIN_TARGET_KG = 40.0
    const val MAX_TARGET_KG = 200.0
    private const val FAR_DATE_DAYS = 300

    // WHO adult BMI classes: below 18.5 is underweight, from 25.0 is overweight.
    private const val BMI_LOW = 18.5
    private const val BMI_HIGH = 25.0
    private const val CM_PER_M = 100.0
    private const val TENTH = 10.0

    fun paceOptions(goal: GoalChoice, weightKg: Double): List<PaceOption> {
        val all =
            when (goal) {
                GoalChoice.CUT -> cutPaces
                GoalChoice.GAIN -> gainPaces
                GoalChoice.MAINTAIN -> return emptyList()
            }.map { PaceOption(it.first, it.second) }
        val allowed =
            if (goal ==
                GoalChoice.CUT
            ) {
                all.filter { percent(it.kgPerWeek, weightKg) <= config.maxCutPercentPerWeek + EPSILON }
            } else {
                all
            }
        return allowed.ifEmpty { listOf(all.first()) }
    }

    fun effectivePace(
        goal: GoalChoice,
        weightKg: Double,
        chosen: Double,
    ): Double {
        val options = paceOptions(goal, weightKg)
        return when {
            options.isEmpty() -> 0.0
            options.any { samePace(it.kgPerWeek, chosen) } -> chosen
            else -> options.lastOrNull { it.kgPerWeek <= chosen }?.kgPerWeek ?: options.first().kgPerWeek
        }
    }

    fun defaultPace(goal: GoalChoice): Double =
        if (goal ==
            GoalChoice.GAIN
        ) {
            cutPaces.first().first
        } else {
            cutPaces[1].first
        }

    fun defaultTarget(goal: GoalChoice, weightKg: Double): Double {
        val raw = if (goal == GoalChoice.GAIN) weightKg * GAIN_TARGET_FACTOR else weightKg * CUT_TARGET_FACTOR
        val halfKg = (raw * HALF_KG).roundToInt() / HALF_KG
        return halfKg.coerceIn(MIN_TARGET_KG, MAX_TARGET_KG)
    }

    fun paceNote(
        goal: GoalChoice,
        weightKg: Double,
        pace: Double,
    ): PaceNote {
        val percent = percent(pace, weightKg)
        val limit = if (goal == GoalChoice.GAIN) config.maxGainPercentPerWeek else config.maxCutPercentPerWeek
        return PaceNote(
            kgPerWeek = pace,
            kcalPerDay = ((config.dailyDelta(pace) / KCAL_STEP).roundToInt() * KCAL_STEP).toInt(),
            percentOfWeightPerWeek = percent,
            aggressive = percent > limit + EPSILON,
            atTopOfRange = goal == GoalChoice.CUT && samePace(pace, paceOptions(goal, weightKg).last().kgPerWeek),
        )
    }

    @Suppress("ReturnCount")
    fun hint(state: OnboardingUiState): GoalHint? {
        val target = state.targetWeightKg ?: return null
        val weight = state.weightKg
        if (state.goal == GoalChoice.CUT && weight <= MIN_TARGET_KG) return GoalHint.NoRoomToCut(MIN_TARGET_KG)
        val diff = ((target - weight) * TENTH).roundToInt() / TENTH
        val wrongSide = (state.goal == GoalChoice.CUT && diff >= 0.0) || (state.goal == GoalChoice.GAIN && diff <= 0.0)
        if (wrongSide) return GoalHint.WrongSide(state.goal, weight)
        val signedPace = if (state.goal == GoalChoice.CUT) -state.effectivePace else state.effectivePace
        val (date, showYear) =
            state.today?.let { dateFor(weight, target, signedPace, it) } ?: (null to false)
        return GoalHint.Estimate(abs(diff), date, showYear, bmiNote(state, target))
    }

    /** Shared by the goal hint and the plan result: the date and whether it needs a year. */
    fun dateFor(
        weightKg: Double,
        targetKg: Double,
        signedPace: Double,
        today: LocalDate,
    ): Pair<LocalDate?, Boolean> {
        val date = ExpectedGoalDate(weightKg, targetKg, signedPace, today)
        return date to (date != null && today.daysUntil(date) > FAR_DATE_DAYS)
    }

    private fun bmiNote(state: OnboardingUiState, target: Double): BmiNote? {
        val meters = state.heightCm / CM_PER_M
        val bmi = target / (meters * meters)
        return when {
            state.goal == GoalChoice.CUT && bmi < BMI_LOW -> BmiNote.TARGET_BELOW_RANGE
            state.goal == GoalChoice.GAIN && bmi >= BMI_HIGH -> BmiNote.TARGET_ABOVE_RANGE
            else -> null
        }
    }

    private fun percent(pace: Double, weightKg: Double) = pace / weightKg * PERCENT
}

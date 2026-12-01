package app.vyta.shared.presentation.goal

import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.Plan
import app.vyta.shared.goals.PlanCalculator
import app.vyta.shared.goals.PlanResult
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.GoalMath
import app.vyta.shared.presentation.onboarding.PaceTag
import kotlinx.datetime.LocalDate
import kotlin.math.abs

private const val PACE_EQUALITY_EPSILON = 1e-9

/** Whether two paces (kg per week) are the same one: paces come out of arithmetic, so no exact `==`. */
fun samePace(a: Double, b: Double): Boolean = abs(a - b) < PACE_EQUALITY_EPSILON

/** Everything one pace row needs to know about the user. [ageYears] is the age today. */
data class PaceRowInput(
    val sex: Sex,
    val ageYears: Int,
    val heightCm: Double,
    val weightKg: Double,
    val activity: ActivityLevel,
    val macros: MacroSettings,
    val goal: GoalChoice,
    val targetKg: Double?,
    /** Magnitude (kg per week) of the pace of the plan in force, to tag that row "сейчас"; null on first run. */
    val currentPaceKgPerWeek: Double?,
    val today: LocalDate,
)

/** One selectable pace with the consequence of choosing it: the daily norm and the estimated date (spec 3.1). */
data class PaceRowPreview(
    val kgPerWeek: Double,
    val tag: PaceTag,
    val kcal: Int,
    /** Null without a target, with a target on the wrong side, or when the pace leads nowhere. */
    val date: LocalDate?,
    val dateShowYear: Boolean,
    /** The calorie floor raised the norm, so the date is based on the slower effective pace. */
    val clamped: Boolean,
    val current: Boolean,
)

/**
 * Per-pace preview shown before the user commits: the norm comes from [PlanCalculator] (never re-implemented here),
 * the date from the EFFECTIVE pace of that norm, like the saved plan does.
 */
object PaceRowPreviews {
    private val config = GoalsConfig()

    fun of(input: PaceRowInput): List<PaceRowPreview> =
        GoalMath.paceOptions(input.goal, input.weightKg).mapNotNull { option ->
            val signed = if (input.goal == GoalChoice.CUT) -option.kgPerWeek else option.kgPerWeek
            val plan = planFor(input, signed) ?: return@mapNotNull null
            val (date, showYear) = dateOf(input, plan.effectiveRateKgPerWeek(config))
            PaceRowPreview(
                kgPerWeek = option.kgPerWeek,
                tag = option.tag,
                kcal = plan.kcalTarget,
                date = date,
                dateShowYear = showYear,
                clamped = plan.warnings.any { it is PlanWarning.BelowFloor && it.clamped },
                current = input.currentPaceKgPerWeek?.let { samePace(it, option.kgPerWeek) } == true,
            )
        }

    /** The norm of a maintain plan: what the user burns. */
    fun maintainKcal(input: PaceRowInput): Int? = planFor(input, 0.0)?.kcalTarget

    private fun dateOf(input: PaceRowInput, effectiveRate: Double): Pair<LocalDate?, Boolean> {
        val target = input.targetKg ?: return null to false
        val wrongSide =
            (input.goal == GoalChoice.CUT && target >= input.weightKg) ||
                (input.goal == GoalChoice.GAIN && target <= input.weightKg)
        return if (wrongSide) null to false else GoalMath.dateFor(input.weightKg, target, effectiveRate, input.today)
    }

    private fun planFor(input: PaceRowInput, signedRate: Double): Plan? {
        val result =
            PlanCalculator.initialPlan(
                BodyProfile(input.sex, input.ageYears, input.heightCm, input.weightKg),
                input.activity,
                signedRate,
                input.macros,
                allowBelowFloor = false,
                config = config,
            )
        return (result as? PlanResult.Success)?.plan
    }
}

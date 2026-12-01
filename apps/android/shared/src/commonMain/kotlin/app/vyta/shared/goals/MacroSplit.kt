package app.vyta.shared.goals

import kotlin.math.roundToInt

/** Protein, fat and carbohydrate grams for a calorie target, plus the warning when carbohydrates would be negative. */
data class MacroSplitResult(
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val warning: PlanWarning.CarbsNegative?,
)

/**
 * The one place that turns a kcal target into macro grams (initial plan and adaptive proposal alike): protein and fat
 * are per-kg of body weight, carbohydrates are the calorie remainder. Grams are rounded to the nearest gram only at
 * the end. Protein and fat alone above the target never hide: carbs become 0 and [MacroSplitResult.warning] says by
 * how many kcal.
 */
object MacroSplit {
    fun of(
        targetKcal: Int,
        weightKg: Double,
        macros: MacroSettings,
        config: GoalsConfig = GoalsConfig(),
    ): MacroSplitResult {
        val protein = macros.proteinGPerKg * weightKg
        val fat = macros.fatGPerKg * weightKg
        val carbKcal = targetKcal - protein * config.kcalPerGramProtein - fat * config.kcalPerGramFat
        val carbs = carbKcal / config.kcalPerGramCarb
        return MacroSplitResult(
            proteinG = protein.roundToInt(),
            fatG = fat.roundToInt(),
            carbG = maxOf(0.0, carbs).roundToInt(),
            warning = if (carbs < 0.0) PlanWarning.CarbsNegative(shortfallKcal = (-carbKcal).roundToInt()) else null,
        )
    }
}

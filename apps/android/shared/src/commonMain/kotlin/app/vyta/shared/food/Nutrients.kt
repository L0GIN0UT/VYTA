package app.vyta.shared.food

import kotlinx.serialization.Serializable

private const val PER_100_G = 100.0

/**
 * Nutrient amounts. Used both for "per 100 g" values of a food and for absolute amounts of a portion.
 * Grams and millilitres are treated 1:1 everywhere (liquids with density ~1).
 *
 * kcal is stored as given (it may come from the label) and is never recomputed from the macros.
 * fiber/sugar/salt are nullable: null means "unknown", which is not the same as 0.
 */
@Serializable
data class Nutrients(
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val fiber: Double? = null,
    val sugar: Double? = null,
    val salt: Double? = null,
) {
    /** Absolute amounts for [grams] of a food whose per-100 g values are `this`. Null stays null. */
    fun forGrams(grams: Double): Nutrients = times(grams / PER_100_G)

    /** Multiplies every known value by [factor]; unknown values stay unknown. */
    operator fun times(factor: Double): Nutrients =
        Nutrients(
            kcal = kcal * factor,
            protein = protein * factor,
            fat = fat * factor,
            carbs = carbs * factor,
            fiber = fiber?.times(factor),
            sugar = sugar?.times(factor),
            salt = salt?.times(factor),
        )

    /**
     * Strict sum: an optional field is known only if it is known on both sides, otherwise null.
     * (Use [PartialSum] where "at least X, N entries unknown" must be shown, e.g. day totals.)
     */
    operator fun plus(other: Nutrients): Nutrients =
        Nutrients(
            kcal = kcal + other.kcal,
            protein = protein + other.protein,
            fat = fat + other.fat,
            carbs = carbs + other.carbs,
            fiber = addStrict(fiber, other.fiber),
            sugar = addStrict(sugar, other.sugar),
            salt = addStrict(salt, other.salt),
        )

    companion object {
        val ZERO = Nutrients(kcal = 0.0, protein = 0.0, fat = 0.0, carbs = 0.0)

        /** Strict sum of [items]; empty gives [ZERO] with unknown optionals. */
        fun sum(items: Iterable<Nutrients>): Nutrients = items.reduceOrNull { acc, item -> acc + item } ?: ZERO

        private fun addStrict(a: Double?, b: Double?): Double? = if (a == null || b == null) null else a + b
    }
}

/**
 * Sum of an optional nutrient over several items. [sum] only covers the [known] items, so when
 * [unknown] > 0 it is a lower bound ("at least") and must not be shown as an exact number.
 *
 * UI rule: `known == 0` (and unknown > 0) shows "—"; `0 < known` with `unknown > 0` shows
 * "≥ X г · нет данных для N из M" (N = unknown, M = known + unknown); a complete sum is shown exactly.
 */
data class PartialSum(
    val sum: Double,
    val known: Int,
    val unknown: Int,
) {
    val isComplete: Boolean get() = unknown == 0

    /** The exact total, or null when any item lacked data. */
    val exactOrNull: Double? get() = if (isComplete) sum else null

    companion object {
        fun of(values: List<Double?>): PartialSum {
            val known = values.filterNotNull()
            return PartialSum(known.sum(), known.size, values.size - known.size)
        }
    }
}

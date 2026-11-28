package app.vyta.shared.food

import kotlinx.serialization.Serializable

private const val PER_100_G = 100.0

/**
 * Nutrient amounts. Used both for "per 100 g" values of a food and for absolute amounts of a portion.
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

    /** Optional fields: null only if both are null, otherwise unknown counts as 0 in the sum. */
    operator fun plus(other: Nutrients): Nutrients =
        Nutrients(
            kcal = kcal + other.kcal,
            protein = protein + other.protein,
            fat = fat + other.fat,
            carbs = carbs + other.carbs,
            fiber = addOptional(fiber, other.fiber),
            sugar = addOptional(sugar, other.sugar),
            salt = addOptional(salt, other.salt),
        )

    companion object {
        val ZERO = Nutrients(kcal = 0.0, protein = 0.0, fat = 0.0, carbs = 0.0)

        fun sum(items: Iterable<Nutrients>): Nutrients = items.fold(ZERO) { acc, item -> acc + item }

        private fun addOptional(a: Double?, b: Double?): Double? =
            if (a == null && b == null) null else (a ?: 0.0) + (b ?: 0.0)
    }
}

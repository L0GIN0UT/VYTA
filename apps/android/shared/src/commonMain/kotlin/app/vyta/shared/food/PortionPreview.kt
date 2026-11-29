package app.vyta.shared.food

import app.vyta.shared.diary.Portion
import kotlin.math.roundToInt

/**
 * What a portion adds to the day, for the product card: the grams and the nutrients that
 * [app.vyta.shared.diary.AddDiaryEntry] would store for the same input (the same rules, checked against it by a
 * parity test), so the number on the "Записать" button is the number that lands in the diary.
 */
data class PortionPreview(
    val grams: Double,
    val nutrients: Nutrients,
) {
    /** Display value; the stored snapshot keeps the exact number. */
    val kcalRounded: Int get() = nutrients.kcal.roundToInt()

    /**
     * Kcal left of [planKcal] once this portion is logged on top of [eatenKcal] (the day's confirmed total);
     * negative when it goes over. The sum is rounded once, like the diary rounds the day total it shows.
     */
    fun remainingKcalAfter(planKcal: Int, eatenKcal: Double): Int = planKcal - (eatenKcal + nutrients.kcal).roundToInt()

    companion object {
        /**
         * The preview of [portion] of a food with [per100] values, or null when the entry would be refused: not a
         * positive finite amount, above [Limits.MAX_ENTRY_GRAMS], or a unit that is not [unit] (the unit the
         * portion refers to; null for plain grams).
         */
        fun of(
            per100: Nutrients,
            portion: Portion,
            unit: FoodUnit?,
        ): PortionPreview? {
            val grams = gramsOf(portion, unit) ?: return null
            val valid = grams.isFinite() && grams > 0.0 && grams <= Limits.MAX_ENTRY_GRAMS
            return if (valid) PortionPreview(grams, per100.forGrams(grams)) else null
        }

        private fun gramsOf(portion: Portion, unit: FoodUnit?): Double? =
            when (portion) {
                is Portion.Grams -> portion.grams
                is Portion.OfUnit -> unit?.takeIf { it.id == portion.unitId }?.toGrams(portion.quantity)
            }
    }
}

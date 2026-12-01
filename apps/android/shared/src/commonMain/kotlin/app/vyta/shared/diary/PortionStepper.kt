package app.vyta.shared.diary

import app.vyta.shared.food.Limits

/**
 * Stepping and typing of a portion in the meal editor. Pure so the rules are tested without a screen: a mass moves
 * by [GRAM_STEP], a household unit by [UNIT_STEP] (half a banana is a real portion); nothing leaves the range the
 * diary accepts.
 */
object PortionStepper {
    const val GRAM_STEP = 10.0
    const val MIN_GRAMS = 1.0
    const val UNIT_STEP = 0.5

    /** The unit count may go down to a half, which is also the step. */
    const val MIN_UNIT_QUANTITY = 0.5

    /**
     * One step up or down. A step that would leave the range stops at the limit (10 g -> 1 g, never "disabled" one
     * step before it); null only when the portion already is at that limit.
     */
    fun step(quantity: ItemQuantity, up: Boolean): ItemQuantity? {
        val current = amount(quantity)
        val delta = if (quantity is ItemQuantity.Mass) GRAM_STEP else UNIT_STEP
        val stepped = withValue(quantity, current + if (up) delta else -delta, clamp = true) ?: return null
        return stepped.takeIf { amount(it) != current }
    }

    /** True when a typed [value] is outside what the diary accepts, so the UI can say so. */
    fun isOutOfRange(quantity: ItemQuantity, value: Double): Boolean = !value.isFinite() || value !in range(quantity)

    private fun amount(quantity: ItemQuantity): Double =
        when (quantity) {
            is ItemQuantity.Mass -> quantity.grams
            is ItemQuantity.Household -> quantity.quantity
        }

    /** A typed number: [value] is grams for a mass and a unit count for a household unit; clamped into range. */
    fun typed(quantity: ItemQuantity, value: Double): ItemQuantity? = withValue(quantity, value, clamp = true)

    /** Range of the typed value in the unit the user sees. */
    fun range(quantity: ItemQuantity): ClosedFloatingPointRange<Double> =
        when (quantity) {
            is ItemQuantity.Mass -> MIN_GRAMS..Limits.MAX_ENTRY_GRAMS
            is ItemQuantity.Household -> MIN_UNIT_QUANTITY..(Limits.MAX_ENTRY_GRAMS / quantity.unitGrams)
        }

    private fun withValue(
        quantity: ItemQuantity,
        value: Double,
        clamp: Boolean,
    ): ItemQuantity? {
        val range = range(quantity)
        val inRange = value.isFinite() && value in range
        val usable =
            when {
                inRange -> value
                clamp && value.isFinite() -> value.coerceIn(range)
                else -> return null
            }
        return when (quantity) {
            is ItemQuantity.Mass -> ItemQuantity.Mass(usable)
            is ItemQuantity.Household -> quantity.copy(quantity = usable)
        }
    }
}

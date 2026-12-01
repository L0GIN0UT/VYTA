package app.vyta.ui.diary

import kotlin.math.abs

private const val NBSP = "\u00A0"
private const val ONE_TOLERANCE = 0.05

/**
 * Counted portions without declining the unit's name. One pattern on every screen:
 * - abbreviations (шт, г, мл, ст. л., ч. л.) read "1 шт", "0,5 ч. л." for every number;
 * - named units (стаканчик, упаковка) read "1 стаканчик" for exactly one, otherwise "стаканчик × 2,5", which is
 *   right for every number in Russian.
 */
internal object HouseholdText {
    private val ABBREVIATIONS = setOf("шт", "г", "кг", "мл", "л")

    /** Short forms and anything written with a full stop ("ст. л."). */
    fun isAbbreviation(unitName: String): Boolean {
        val name = unitName.trim().lowercase()
        return name in ABBREVIATIONS || name.contains('.')
    }

    /** [amount] is the already formatted count ("2,5"). */
    fun quantity(
        quantity: Double,
        unitName: String,
        amount: String,
    ): String {
        val unit = unitName.trim().replace(" ", NBSP)
        return when {
            isAbbreviation(unitName) || abs(quantity - 1.0) < ONE_TOLERANCE -> "$amount$NBSP$unit"
            else -> "$unit$NBSP×$NBSP$amount"
        }
    }

    /** The unit shown after a number in a stepper field: "шт", "× стаканчик". */
    fun suffix(unitName: String): String {
        val unit = unitName.trim().replace(" ", NBSP)
        // A plain space after the sign: in a narrow field the name may drop to the second line.
        return if (isAbbreviation(unitName)) unit else "× $unit"
    }
}

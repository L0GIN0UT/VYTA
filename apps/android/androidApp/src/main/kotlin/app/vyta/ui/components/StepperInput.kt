package app.vyta.ui.components

/** Parsing of a number typed into a stepper; pure so it is unit-tested without a UI. */
object StepperInput {
    private val plainNumber = Regex("""-?(\d+\.?\d*|\.\d+)""")

    /**
     * Accepts "250", "78,4", "78.4", ".5" and thousands grouped by spaces ("10 250"); anything else (letters,
     * exponents, several separators) is rejected with null so the caller can keep the old value. A number is
     * clamped into [min]..[max] rather than rejected: typing 999 into a 300 kg field means "as much as allowed".
     */
    fun parse(
        text: String,
        min: Double,
        max: Double,
    ): Double? {
        val cleaned = text.filterNot { it.isWhitespace() || it == ' ' || it == ' ' }.replace(',', '.')
        val value = if (plainNumber.matches(cleaned)) cleaned.toDoubleOrNull() else null
        return value?.takeIf { it.isFinite() }?.coerceIn(min, max)
    }

    /** The displayed value as text to edit: no grouping spaces, decimal comma kept. */
    fun editableText(valueText: String): String = valueText.filterNot { it.isWhitespace() || it == ' ' || it == ' ' }
}

/** Timing of press-and-hold auto-repeat: wait, then step at a shortening interval down to a floor. */
object StepperRepeat {
    /** Pause before the repeat starts, longer than a long-press so a normal tap never repeats. */
    const val HOLD_DELAY_MILLIS = 400L
    const val START_INTERVAL_MILLIS = 160L
    const val MIN_INTERVAL_MILLIS = 40L
    private const val SPEED_UP_PERCENT = 85L
    private const val PERCENT = 100L

    fun nextInterval(current: Long): Long = (current * SPEED_UP_PERCENT / PERCENT).coerceAtLeast(MIN_INTERVAL_MILLIS)
}

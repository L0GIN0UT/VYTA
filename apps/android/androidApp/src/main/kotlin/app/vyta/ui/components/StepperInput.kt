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

    /**
     * Whether [text] may stay in the field while typing: digits with at most one separator, no more whole digits
     * than [max] has ("100000" cannot be typed into a 200 kg field) and at most [MAX_DECIMALS] after the separator.
     * An empty field is allowed (the user is about to type); the value is still clamped on commit.
     */
    fun fitsWhileTyping(text: String, max: Double): Boolean {
        if (text.isEmpty()) return true
        if (!text.all { it.isDigit() || it == ',' || it == '.' }) return false
        val parts = text.split(',', '.')
        if (parts.size > 2) return false
        val wholeDigits = max.toLong().toString().length
        return parts[0].length <= wholeDigits && (parts.getOrNull(1)?.length ?: 0) <= MAX_DECIMALS
    }

    private const val MAX_DECIMALS = 1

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

package app.vyta.shared.format

import kotlin.math.abs
import kotlin.math.floor

/**
 * Russian-style number formatting independent of the platform locale:
 * non-breaking space as the thousands separator, comma as the decimal separator.
 */
object NumberFormat {
    private const val NBSP = '\u00A0'
    private const val GROUP_SIZE = 3
    private const val RADIX = 10
    private const val HALF = 0.5
    private const val MAX_FRACTION_DIGITS = 6

    // Below 2^53 so the scaled value is exactly representable and fits a Long.
    private const val MAX_SCALED = 9.0e15

    fun integer(value: Int): String = integer(value.toLong())

    fun integer(value: Long): String {
        // Not abs(): abs(Long.MIN_VALUE) overflows.
        val digits = value.toString().removePrefix("-")
        val grouped = groupDigits(digits)
        return if (value < 0) "-$grouped" else grouped
    }

    /**
     * Rounds half away from zero (half-up on the decimal value as stored in binary floating point,
     * so 0.15 may round either way), then renders with exactly [fractionDigits] digits after the comma.
     * For display only: never feed the result back into nutrition math.
     */
    fun decimal(value: Double, fractionDigits: Int): String {
        require(value.isFinite()) { "value must be finite" }
        require(fractionDigits in 0..MAX_FRACTION_DIGITS) { "fractionDigits must be in 0..$MAX_FRACTION_DIGITS" }
        val scale = pow10(fractionDigits)
        require(abs(value) * scale < MAX_SCALED) { "value is too large to format" }
        val scaled = floor(abs(value) * scale + HALF).toLong()
        val whole = scaled / scale
        val fraction = scaled % scale
        val negative = value < 0 && scaled != 0L
        val body =
            if (fractionDigits == 0) {
                integer(whole)
            } else {
                integer(whole) + "," + fraction.toString().padStart(fractionDigits, '0')
            }
        return if (negative) "-$body" else body
    }

    private fun groupDigits(digits: String): String =
        digits
            .reversed()
            .chunked(GROUP_SIZE)
            .joinToString(NBSP.toString())
            .reversed()

    private fun pow10(exponent: Int): Long {
        var result = 1L
        repeat(exponent) { result *= RADIX }
        return result
    }
}

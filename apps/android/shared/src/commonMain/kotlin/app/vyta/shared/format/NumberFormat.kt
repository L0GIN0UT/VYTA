package app.vyta.shared.format

import kotlin.math.abs
import kotlin.math.floor

/**
 * Russian-style number formatting independent of the platform locale:
 * non-breaking space as the thousands separator, comma as the decimal separator.
 */
object NumberFormat {
    private const val NBSP = ' '
    private const val GROUP_SIZE = 3
    private const val RADIX = 10
    private const val HALF = 0.5

    fun integer(value: Int): String = integer(value.toLong())

    fun integer(value: Long): String {
        val digits = abs(value).toString()
        val grouped = groupDigits(digits)
        return if (value < 0) "-$grouped" else grouped
    }

    /** Rounds half away from zero, then renders with exactly [fractionDigits] digits after the comma. */
    fun decimal(value: Double, fractionDigits: Int): String {
        require(fractionDigits >= 0) { "fractionDigits must be >= 0" }
        val scale = pow10(fractionDigits)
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

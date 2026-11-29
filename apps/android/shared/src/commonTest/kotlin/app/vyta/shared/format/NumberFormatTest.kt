package app.vyta.shared.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NumberFormatTest {
    @Test
    fun groupsThousandsWithNonBreakingSpace() {
        assertEquals("1\u00A0730", NumberFormat.integer(1730))
        assertEquals("12\u00A0500", NumberFormat.integer(12_500))
        assertEquals("1\u00A0000\u00A0000", NumberFormat.integer(1_000_000))
    }

    @Test
    fun leavesShortNumbersUntouched() {
        assertEquals("0", NumberFormat.integer(0))
        assertEquals("999", NumberFormat.integer(999))
    }

    @Test
    fun keepsMinusSignForNegatives() {
        assertEquals("-1\u00A0200", NumberFormat.integer(-1200))
    }

    @Test
    fun formatsDecimalWithCommaAndFixedDigits() {
        assertEquals("78,4", NumberFormat.decimal(78.4, fractionDigits = 1))
        assertEquals("78,0", NumberFormat.decimal(78.0, fractionDigits = 1))
        assertEquals("1\u00A0234,5", NumberFormat.decimal(1234.5, fractionDigits = 1))
    }

    @Test
    fun decimalRoundsHalfAwayFromZero() {
        assertEquals("0,3", NumberFormat.decimal(0.25, fractionDigits = 1))
        assertEquals("-0,3", NumberFormat.decimal(-0.25, fractionDigits = 1))
    }

    @Test
    fun decimalWithZeroDigitsIsInteger() {
        assertEquals("1\u00A0731", NumberFormat.decimal(1730.6, fractionDigits = 0))
    }

    @Test
    fun handlesLongMinValue() {
        assertEquals("-9\u00A0223\u00A0372\u00A0036\u00A0854\u00A0775\u00A0808", NumberFormat.integer(Long.MIN_VALUE))
    }

    @Test
    fun decimalRejectsNonFiniteValues() {
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(Double.NaN, 1) }
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(Double.POSITIVE_INFINITY, 1) }
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(Double.NEGATIVE_INFINITY, 1) }
    }

    @Test
    fun decimalRejectsFractionDigitsOutOfRange() {
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(1.0, -1) }
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(1.0, 7) }
        assertEquals("1,000000", NumberFormat.decimal(1.0, 6))
    }

    @Test
    fun decimalRejectsValuesThatWouldOverflow() {
        assertFailsWith<IllegalArgumentException> { NumberFormat.decimal(1e300, 2) }
    }

    @Test
    fun negativeValueRoundingToZeroHasNoMinusSign() {
        assertEquals("0,0", NumberFormat.decimal(-0.04, 1))
    }
}

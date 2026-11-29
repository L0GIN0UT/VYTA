package app.vyta.shared.format

import kotlin.test.Test
import kotlin.test.assertEquals

class NumberFormatTest {
    @Test
    fun groupsThousandsWithNonBreakingSpace() {
        assertEquals("1 730", NumberFormat.integer(1730))
        assertEquals("12 500", NumberFormat.integer(12_500))
        assertEquals("1 000 000", NumberFormat.integer(1_000_000))
    }

    @Test
    fun leavesShortNumbersUntouched() {
        assertEquals("0", NumberFormat.integer(0))
        assertEquals("999", NumberFormat.integer(999))
    }

    @Test
    fun keepsMinusSignForNegatives() {
        assertEquals("-1 200", NumberFormat.integer(-1200))
    }

    @Test
    fun formatsDecimalWithCommaAndFixedDigits() {
        assertEquals("78,4", NumberFormat.decimal(78.4, fractionDigits = 1))
        assertEquals("78,0", NumberFormat.decimal(78.0, fractionDigits = 1))
        assertEquals("1 234,5", NumberFormat.decimal(1234.5, fractionDigits = 1))
    }

    @Test
    fun decimalRoundsHalfAwayFromZero() {
        assertEquals("0,3", NumberFormat.decimal(0.25, fractionDigits = 1))
        assertEquals("-0,3", NumberFormat.decimal(-0.25, fractionDigits = 1))
    }

    @Test
    fun decimalWithZeroDigitsIsInteger() {
        assertEquals("1 731", NumberFormat.decimal(1730.6, fractionDigits = 0))
    }
}

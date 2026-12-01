package app.vyta.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StepperInputTest {
    private fun parse(
        text: String,
        min: Double = 0.0,
        max: Double = 300.0,
    ) = StepperInput.parse(text, min, max)

    @Test
    fun parsesIntegersAndBothDecimalSeparators() {
        assertEquals(250.0, parse("250"))
        assertEquals(78.4, parse("78,4"))
        assertEquals(78.4, parse("78.4"))
        assertEquals(0.5, parse(".5"))
    }

    @Test
    fun ignoresSurroundingAndGroupingSpaces() {
        assertEquals(10250.0, parse(" 10 250 ", max = 20_000.0))
        assertEquals(10250.0, parse("10 250", max = 20_000.0))
    }

    @Test
    fun clampsToTheBounds() {
        assertEquals(300.0, parse("999"))
        assertEquals(30.0, parse("5", min = 30.0))
        assertEquals(0.0, parse("-4"))
    }

    @Test
    fun rejectsTextThatIsNotAPlainNumber() {
        assertNull(parse(""))
        assertNull(parse("   "))
        assertNull(parse("abc"))
        assertNull(parse("12abc"))
        assertNull(parse("1e3"))
        assertNull(parse("1.2.3"))
        assertNull(parse("NaN"))
        assertNull(parse("-"))
    }

    @Test
    fun editableTextDropsGroupingButKeepsTheDecimalComma() {
        assertEquals("10250", StepperInput.editableText("10 250"))
        assertEquals("78,4", StepperInput.editableText("78,4"))
    }

    @Test
    fun holdingAcceleratesFromASlowStartDownToAFloor() {
        val delays =
            generateSequence(
                StepperRepeat.START_INTERVAL_MILLIS,
            ) { StepperRepeat.nextInterval(it) }.take(40).toList()

        assertEquals(StepperRepeat.START_INTERVAL_MILLIS, delays.first())
        assertTrue(delays.zipWithNext().all { (a, b) -> b <= a })
        assertEquals(StepperRepeat.MIN_INTERVAL_MILLIS, delays.last())
        assertTrue(StepperRepeat.HOLD_DELAY_MILLIS > StepperRepeat.START_INTERVAL_MILLIS)
    }

    @Test
    fun typingStopsAtTheDigitsTheMaximumHas() {
        assertTrue(StepperInput.fitsWhileTyping("", 200.0))
        assertTrue(StepperInput.fitsWhileTyping("199", 200.0))
        assertTrue(StepperInput.fitsWhileTyping("78,5", 200.0))
        assertTrue(StepperInput.fitsWhileTyping("10250", 10_250.0))
        assertFalse(StepperInput.fitsWhileTyping("1000", 200.0))
        assertFalse(StepperInput.fitsWhileTyping("78,55", 200.0))
        assertFalse(StepperInput.fitsWhileTyping("7,8,5", 200.0))
        assertFalse(StepperInput.fitsWhileTyping("7e5", 200.0))
    }
}

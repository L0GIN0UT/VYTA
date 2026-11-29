package app.vyta.shared.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DayProgressTest {
    private val eps = 1e-9

    @Test
    fun remainingIsGoalMinusConfirmedOnly() {
        val p = DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 490)
        assertEquals(1730, p.remainingKcal)
        assertFalse(p.isOverGoal)
    }

    @Test
    fun segmentsAreFractionsOfGoal() {
        val p = DayProgress.of(goalKcal = 2000, eatenKcal = 500, draftKcal = 250)
        assertEquals(0.25, p.eatenFraction, eps)
        assertEquals(0.125, p.draftFraction, eps)
    }

    @Test
    fun draftExceedingGoalScalesSegmentsToFullBarWithoutGoingOver() {
        val p = DayProgress.of(goalKcal = 1000, eatenKcal = 800, draftKcal = 500)
        assertEquals(200, p.remainingKcal)
        assertFalse(p.isOverGoal)
        assertEquals(1.0, p.eatenFraction + p.draftFraction, eps)
        assertEquals(800.0 / 1300.0, p.eatenFraction, eps)
    }

    @Test
    fun overGoalReportsExcessAndFillsBar() {
        val p = DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 0)
        assertTrue(p.isOverGoal)
        assertEquals(-230, p.remainingKcal)
        assertEquals(230, p.overKcal)
        assertEquals(1.0, p.eatenFraction, eps)
    }

    @Test
    fun zeroGoalYieldsEmptyBarWithoutDivisionByZero() {
        val p = DayProgress.of(goalKcal = 0, eatenKcal = 100, draftKcal = 0)
        assertEquals(0.0, p.eatenFraction, eps)
        assertEquals(0.0, p.draftFraction, eps)
    }

    @Test
    fun negativeInputsAreClampedToZero() {
        val p = DayProgress.of(goalKcal = 2000, eatenKcal = -5, draftKcal = -10)
        assertEquals(0.0, p.eatenFraction, eps)
        assertEquals(0.0, p.draftFraction, eps)
        assertEquals(2000, p.remainingKcal)
    }
}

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
        assertEquals(0.0, p.overFraction, eps)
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
    fun overGoalSplitsBarIntoPlanAndExcess() {
        val p = DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 0)
        assertTrue(p.hasGoal)
        assertTrue(p.isOverGoal)
        assertEquals(-230, p.remainingKcal)
        assertEquals(230, p.overKcal)
        assertEquals(2150.0 / 2380.0, p.eatenFraction, eps)
        assertEquals(230.0 / 2380.0, p.overFraction, eps)
        assertEquals(0.0, p.draftFraction, eps)
        assertEquals(1.0, p.eatenFraction + p.overFraction, eps)
    }

    @Test
    fun overGoalIgnoresDraftInTheBar() {
        val p = DayProgress.of(goalKcal = 1000, eatenKcal = 1200, draftKcal = 300)
        assertTrue(p.isOverGoal)
        assertEquals(0.0, p.draftFraction, eps)
        assertEquals(1.0, p.eatenFraction + p.overFraction, eps)
    }

    @Test
    fun exactlyAtGoalIsNotOver() {
        val p = DayProgress.of(goalKcal = 2000, eatenKcal = 2000, draftKcal = 0)
        assertFalse(p.isOverGoal)
        assertEquals(0, p.remainingKcal)
        assertEquals(0.0, p.overFraction, eps)
        assertEquals(1.0, p.eatenFraction, eps)
    }

    @Test
    fun zeroGoalMeansNoGoalStateNeverOver() {
        val p = DayProgress.of(goalKcal = 0, eatenKcal = 100, draftKcal = 0)
        assertFalse(p.hasGoal)
        assertFalse(p.isOverGoal)
        assertEquals(0, p.remainingKcal)
        assertEquals(0, p.overKcal)
        assertEquals(0.0, p.eatenFraction, eps)
        assertEquals(0.0, p.draftFraction, eps)
        assertEquals(0.0, p.overFraction, eps)
    }

    @Test
    fun negativeInputsAreClampedToZero() {
        val p = DayProgress.of(goalKcal = 2000, eatenKcal = -5, draftKcal = -10)
        assertTrue(p.hasGoal)
        assertEquals(0.0, p.eatenFraction, eps)
        assertEquals(0.0, p.draftFraction, eps)
        assertEquals(2000, p.remainingKcal)
    }

    @Test
    fun hugeInputsAreClampedInsteadOfOverflowing() {
        val p = DayProgress.of(goalKcal = Int.MAX_VALUE, eatenKcal = Int.MAX_VALUE, draftKcal = Int.MAX_VALUE)
        assertEquals(DayProgress.MAX_KCAL, p.goalKcal)
        assertEquals(0, p.remainingKcal)
        assertTrue(p.eatenFraction in 0.0..1.0)
        assertTrue(p.draftFraction in 0.0..1.0)
        assertEquals(1.0, p.eatenFraction + p.draftFraction, eps)
    }
}

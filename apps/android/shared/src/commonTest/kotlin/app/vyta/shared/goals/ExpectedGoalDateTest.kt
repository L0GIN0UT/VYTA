package app.vyta.shared.goals

import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.DatePeriod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExpectedGoalDateTest {
    private val today = LocalDate(2026, 3, 10)

    private fun inWeeks(weeks: Int) = today.plus(DatePeriod(days = weeks * DAYS_PER_WEEK))

    @Test
    fun cutIsWholeWeeksAhead() {
        assertEquals(inWeeks(10), ExpectedGoalDate(80.0, 75.0, -0.5, today))
    }

    @Test
    fun gainWorksTheSameWay() {
        assertEquals(inWeeks(8), ExpectedGoalDate(70.0, 72.0, 0.25, today))
    }

    @Test
    fun partialWeekRoundsUp() {
        assertEquals(inWeeks(4), ExpectedGoalDate(80.0, 79.0, -0.3, today))
    }

    @Test
    fun floatingPointNoiseDoesNotAddAWeek() {
        // (80.3 - 79.1) / 0.4 is 3.0000000000000071 in IEEE doubles; the answer is exactly three weeks.
        assertEquals(inWeeks(3), ExpectedGoalDate(80.3, 79.1, -0.4, today))
    }

    @Test
    fun maintainAndZeroRateHaveNoDate() {
        assertNull(ExpectedGoalDate(80.0, 75.0, 0.0, today))
        assertNull(ExpectedGoalDate(80.0, 80.0, 0.0, today))
    }

    @Test
    fun rateAwayFromTheTargetHasNoDate() {
        assertNull(ExpectedGoalDate(80.0, 75.0, 0.5, today))
        assertNull(ExpectedGoalDate(70.0, 75.0, -0.5, today))
    }

    @Test
    fun alreadyAtTheTargetIsToday() {
        assertEquals(today, ExpectedGoalDate(75.0, 75.0, -0.5, today))
    }

    @Test
    fun nonFiniteInputsHaveNoDate() {
        assertNull(ExpectedGoalDate(Double.NaN, 75.0, -0.5, today))
        assertNull(ExpectedGoalDate(80.0, Double.POSITIVE_INFINITY, 0.5, today))
        assertNull(ExpectedGoalDate(80.0, 75.0, Double.NaN, today))
    }

    @Test
    fun anAbsurdlySlowRateHasNoMeaningfulDate() {
        assertNull(ExpectedGoalDate(300.0, 30.0, -0.0001, today))
    }

    @Test
    fun theHorizonLimitIsInclusive() {
        val limit = ExpectedGoalDate.MAX_WEEKS
        assertEquals(inWeeks(limit), ExpectedGoalDate(100.0, 100.0 - limit * 0.1, -0.1, today))
        assertNull(ExpectedGoalDate(100.0, 100.0 - (limit + 1) * 0.1, -0.1, today))
    }

    private companion object {
        const val DAYS_PER_WEEK = 7
    }
}

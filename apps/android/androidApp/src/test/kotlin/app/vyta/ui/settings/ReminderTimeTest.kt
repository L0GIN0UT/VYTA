package app.vyta.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class ReminderTimeTest {
    @Test
    fun aTimeOffTheFiveMinuteGridOpensOnTheNearestStepWithinTheSameHour() {
        assertEquals(7 * 60 + 35, ReminderTime.snap(7 * 60 + 33))
        assertEquals(7 * 60 + 30, ReminderTime.snap(7 * 60 + 32))
        assertEquals(7 * 60 + 55, ReminderTime.snap(7 * 60 + 58))
        assertEquals(0, ReminderTime.snap(0))
    }

    @Test
    fun quickPicksAreTheHourBeforeTheHourAndTheHourAfterWrappingAroundMidnight() {
        assertEquals(listOf(7 * 60, 8 * 60, 9 * 60), ReminderTime.presets(8 * 60 + 30))
        assertEquals(listOf(23 * 60, 0, 60), ReminderTime.presets(15))
        assertEquals(listOf(22 * 60, 23 * 60, 0), ReminderTime.presets(23 * 60 + 45))
    }

    @Test
    fun theWheelsOfferEveryHourAndMinutesInStepsOfFive() {
        assertEquals(24, ReminderTime.hourValues.size)
        assertEquals(listOf(0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55), ReminderTime.minuteValues)
    }
}

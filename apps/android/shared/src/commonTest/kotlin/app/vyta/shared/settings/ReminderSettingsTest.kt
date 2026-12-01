package app.vyta.shared.settings

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReminderSettingsTest {
    @Test
    fun defaultsAreOffAndEncodeDecodeRoundTrips() {
        assertFalse(ReminderSettings().anyEnabled)
        val settings =
            ReminderSettings()
                .withMeal("breakfast", ReminderConfig(true, 9 * 60))
                .withMeal("custom-1", ReminderConfig(false, null))
                .copy(weighIn = ReminderConfig(true, 450))
        assertEquals(settings, ReminderSettings.decode(settings.encode()))
        assertTrue(settings.anyEnabled)
    }

    @Test
    fun damagedTextIsDroppedPartByPart() {
        assertEquals(ReminderSettings(), ReminderSettings.decode(null))
        assertEquals(ReminderSettings(), ReminderSettings.decode("garbage"))
        val decoded = ReminderSettings.decode("meal:lunch=1@9999;meal:dinner=1@1170;weigh=x@y")
        assertEquals(mapOf("dinner" to ReminderConfig(true, 1170)), decoded.meals)
        assertEquals(ReminderConfig(), decoded.weighIn)
    }

    @Test
    fun mealLookupFallsBackToOff() {
        assertEquals(ReminderConfig(), ReminderSettings().meal("breakfast"))
    }

    private fun millis(
        date: LocalDate,
        hour: Int,
        minute: Int,
        zone: TimeZone,
    ) = LocalDateTime(date.year, date.month, date.day, hour, minute).toInstant(zone).toEpochMilliseconds()

    @Test
    fun nextFireIsTodayWhenTheTimeIsAhead() {
        val zone = TimeZone.of("Europe/Moscow")
        val day = LocalDate(2026, 11, 29)
        val now = millis(day, 8, 0, zone)
        assertEquals(millis(day, 9, 0, zone), ReminderClock.nextFireMillis(now, 9 * 60, zone))
    }

    @Test
    fun nextFireIsTomorrowWhenTheTimePassedOrIsNow() {
        val zone = TimeZone.of("Europe/Moscow")
        val day = LocalDate(2026, 11, 29)
        val tomorrow = LocalDate(2026, 11, 30)
        val now = millis(day, 9, 0, zone)
        assertEquals(millis(tomorrow, 9, 0, zone), ReminderClock.nextFireMillis(now, 9 * 60, zone))
        assertEquals(millis(tomorrow, 7, 30, zone), ReminderClock.nextFireMillis(millis(day, 22, 0, zone), 450, zone))
    }

    @Test
    fun clockTimeSurvivesADaylightSavingChange() {
        val zone = TimeZone.of("Europe/Berlin")
        // Clocks go forward on 2026-03-29; 09:00 the next morning is still 09:00 local.
        val now = millis(LocalDate(2026, 3, 28), 12, 0, zone)
        assertEquals(millis(LocalDate(2026, 3, 29), 9, 0, zone), ReminderClock.nextFireMillis(now, 9 * 60, zone))
        val after = millis(LocalDate(2026, 3, 29), 12, 0, zone)
        assertEquals(millis(LocalDate(2026, 3, 30), 9, 0, zone), ReminderClock.nextFireMillis(after, 9 * 60, zone))
    }
}

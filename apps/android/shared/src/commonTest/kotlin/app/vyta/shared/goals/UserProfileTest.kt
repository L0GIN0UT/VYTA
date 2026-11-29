package app.vyta.shared.goals

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class UserProfileTest {
    private fun profile(recordedOn: LocalDate, age: Int = 30) =
        UserProfile(Sex.FEMALE, age, recordedOn, 168.0, 62.0, ActivityLevel.LIGHT, updatedAt = 1L)

    @Test
    fun ageStaysTheSameWithinTheFirstYear() {
        assertEquals(30, profile(LocalDate(2026, 3, 10)).ageOn(LocalDate(2027, 3, 9)))
    }

    @Test
    fun ageGrowsByOnePerFullYearSinceRecording() {
        assertEquals(31, profile(LocalDate(2026, 3, 10)).ageOn(LocalDate(2027, 3, 10)))
        assertEquals(33, profile(LocalDate(2026, 3, 10)).ageOn(LocalDate(2029, 12, 31)))
    }

    @Test
    fun aClockBehindTheRecordingDateNeverMakesTheUserYounger() {
        assertEquals(30, profile(LocalDate(2026, 3, 10)).ageOn(LocalDate(2025, 1, 1)))
    }

    @Test
    fun anAgeRecordedBeforeALeapDayGrowsOnTheLeapDayItself() {
        val recorded = profile(LocalDate(2023, 2, 28), age = 30)

        assertEquals(30, recorded.ageOn(LocalDate(2024, 2, 27)))
        assertEquals(31, recorded.ageOn(LocalDate(2024, 2, 28)))
        assertEquals(31, recorded.ageOn(LocalDate(2024, 2, 29)))
    }

    @Test
    fun leapDayRecordingCountsTheYearOnMarchFirstInNonLeapYears() {
        assertEquals(30, profile(LocalDate(2024, 2, 29)).ageOn(LocalDate(2025, 2, 28)))
        assertEquals(31, profile(LocalDate(2024, 2, 29)).ageOn(LocalDate(2025, 3, 1)))
    }
}

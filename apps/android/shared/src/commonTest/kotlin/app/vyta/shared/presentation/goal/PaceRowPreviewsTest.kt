package app.vyta.shared.presentation.goal

import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.PaceTag
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaceRowPreviewsTest {
    private val today = LocalDate(2026, 11, 29)

    @Suppress("LongParameterList") // a test builder with defaults
    private fun body(
        sex: Sex = Sex.MALE,
        heightCm: Double = 180.0,
        weightKg: Double = 78.4,
        goal: GoalChoice = GoalChoice.CUT,
        target: Double? = 72.0,
        current: Double? = null,
        activity: ActivityLevel = ActivityLevel.MODERATE,
    ) = PaceRowInput(
        sex = sex,
        ageYears = 34,
        heightCm = heightCm,
        weightKg = weightKg,
        activity = activity,
        macros = MacroSettings(),
        goal = goal,
        targetKg = target,
        currentPaceKgPerWeek = current,
        today = today,
    )

    @Test
    fun cutRowsGiveKcalAndDatePerPace() {
        val rows = PaceRowPreviews.of(body())
        assertEquals(listOf(0.25, 0.5, 0.75), rows.map { it.kgPerWeek })
        assertEquals(listOf(2430, 2150, 1880), rows.map { it.kcal })
        assertEquals(listOf(PaceTag.SOFT, PaceTag.USUAL, PaceTag.FAST), rows.map { it.tag })
        // 6.4 kg at 0.5 kg/week = 13 whole weeks.
        assertEquals(LocalDate(2027, 2, 28), rows[1].date)
        assertTrue(rows.all { !it.clamped })
    }

    @Test
    fun currentPaceIsTagged() {
        val rows = PaceRowPreviews.of(body(current = 0.5))
        assertEquals(listOf(false, true, false), rows.map { it.current })
    }

    @Test
    fun noCurrentTagWhenNothingMatches() {
        assertTrue(PaceRowPreviews.of(body(current = null)).none { it.current })
        assertTrue(PaceRowPreviews.of(body(current = 0.6)).none { it.current })
    }

    @Test
    fun floorRaisesKcalAndMovesTheDateLater() {
        val rows =
            PaceRowPreviews.of(
                body(
                    sex = Sex.FEMALE,
                    heightCm = 150.0,
                    weightKg = 75.0,
                    target = 65.0,
                    activity = ActivityLevel.SEDENTARY,
                ),
            )
        val fast = rows.last()
        assertEquals(0.75, fast.kgPerWeek)
        assertTrue(fast.clamped)
        // BMR 1356.5 is above the 1200 floor of a woman, so the floor is the BMR rounded up to 10.
        assertEquals(1360, fast.kcal)
        assertTrue(rows.all { it.kcal >= 1360 })
        // 10 kg at the requested 0.75 would be 14 weeks; the floor norm gives a much slower effective pace.
        val requestedDays = 14 * 7
        val date = assertNotNull(fast.date)
        assertTrue(date.toEpochDays() - today.toEpochDays() > requestedDays)
    }

    @Test
    fun aCutPaceAboveOnePercentOfWeightIsNotOffered() {
        val rows = PaceRowPreviews.of(body(weightKg = 52.2, heightCm = 165.0, sex = Sex.FEMALE, target = 48.0))
        assertEquals(listOf(0.25, 0.5), rows.map { it.kgPerWeek })
    }

    @Test
    fun gainRowsHaveTwoPacesAboveTheExpenditure() {
        val rows = PaceRowPreviews.of(body(goal = GoalChoice.GAIN, target = 82.0))
        assertEquals(listOf(0.25, 0.5), rows.map { it.kgPerWeek })
        assertTrue(rows.all { it.kcal > 2703 })
        assertTrue(rows.all { it.date != null })
    }

    @Test
    fun wrongSideTargetHasNoDate() {
        val rows = PaceRowPreviews.of(body(target = 90.0))
        assertTrue(rows.all { it.date == null })
        assertEquals(3, rows.size)
    }

    @Test
    fun missingTargetHasNoDate() {
        assertNull(PaceRowPreviews.of(body(target = null)).first().date)
    }

    @Test
    fun maintainHasNoRowsAndNormIsTheExpenditure() {
        val input = body(goal = GoalChoice.MAINTAIN, target = null)
        assertTrue(PaceRowPreviews.of(input).isEmpty())
        assertEquals(2700, PaceRowPreviews.maintainKcal(input))
    }
}

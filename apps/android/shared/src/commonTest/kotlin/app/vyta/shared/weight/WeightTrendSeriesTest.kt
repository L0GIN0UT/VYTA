@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class WeightTrendSeriesTest {
    private fun entry(day: Int, kg: Double) = WeightEntry(LocalDate(2026, 3, day), kg, 1, 1)

    @Test
    fun theFirstTrendValueIsTheFirstWeight() {
        val points = WeightTrendSeries.of(listOf(entry(1, 80.0)))

        assertEquals(listOf(WeightPoint(LocalDate(2026, 3, 1), 80.0, 80.0)), points)
    }

    @Test
    fun dailyWeighInsFollowThePlainEmaWithAlphaOneTenth() {
        // trend_1 = 80; trend_2 = 80 + 0.1 * (79 - 80) = 79.9; trend_3 = 79.9 + 0.1 * (78 - 79.9) = 79.71
        val points = WeightTrendSeries.of(listOf(entry(1, 80.0), entry(2, 79.0), entry(3, 78.0)))

        assertEquals(listOf(80.0, 79.9, 79.71), points.map { it.trendKg.let { t -> kotlin.math.round(t * 1e6) / 1e6 } })
        assertEquals(listOf(80.0, 79.0, 78.0), points.map { it.weightKg })
    }

    @Test
    fun aGapMakesTheNewWeighInCountMoreBecauseAlphaIsCompoundedPerDay() {
        // gap 2 days: alphaEff = 1 - 0.9^2 = 0.19; trend = 80 + 0.19 * (79 - 80) = 79.81
        val points = WeightTrendSeries.of(listOf(entry(1, 80.0), entry(3, 79.0)))

        assertEquals(79.81, points.last().trendKg, 1e-9)
    }

    @Test
    fun entriesAreSortedByDateWhateverTheInputOrder() {
        val points = WeightTrendSeries.of(listOf(entry(3, 78.0), entry(1, 80.0), entry(2, 79.0)))

        assertEquals(listOf(1, 2, 3), points.map { it.date.day })
    }

    @Test
    fun noEntriesGiveNoPoints() {
        assertEquals(emptyList(), WeightTrendSeries.of(emptyList()))
    }
}

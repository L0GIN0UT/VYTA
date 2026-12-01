@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.progress

import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.WeightPoint
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChartMathTest {
    private val start = LocalDate(2026, 11, 2) // a Monday

    private fun day(offset: Int) = start.plus(DatePeriod(days = offset))

    private fun point(
        offset: Int,
        kg: Double,
        trend: Double = kg,
    ) = WeightPoint(day(offset), kg, trend)

    private fun intake(
        offset: Int,
        kcal: Int?,
        target: Int? = 2000,
        today: Boolean = false,
        outlier: Boolean = false,
    ) = DayIntake(day(offset), kcal?.toDouble(), target, completed = false, isToday = today, outlier = outlier)

    // ---- niceTicks ----

    @Test
    fun aNarrowWeightRangeIsWidenedToAtLeastTwoKilogramsAroundItsCentre() {
        val ticks = ChartMath.niceTicks(80.1, 80.4, minSpan = 2.0)

        assertTrue(ticks.max - ticks.min >= 2.0)
        assertTrue(ticks.min <= 80.1 && ticks.max >= 80.4)
        assertTrue(ticks.min > 0.0, "a weight axis never starts from zero")
    }

    @Test
    fun ticksAreMultiplesOfANiceStepAndAtMostFive() {
        val ticks = ChartMath.niceTicks(79.2, 82.0, minSpan = 2.0)

        assertEquals(listOf(79.0, 80.0, 81.0, 82.0), ticks.values)
        assertEquals(1.0, ticks.step)
    }

    @Test
    fun aWideRangeUsesALargerStepSoThereAreFewTicks() {
        val ticks = ChartMath.niceTicks(62.3, 91.7, minSpan = 2.0)

        assertEquals(10.0, ticks.step)
        assertEquals(listOf(60.0, 70.0, 80.0, 90.0, 100.0), ticks.values)
    }

    @Test
    fun aRangeAlreadyWideEnoughIsNotStretched() {
        val ticks = ChartMath.niceTicks(80.0, 84.0, minSpan = 2.0)

        assertEquals(80.0, ticks.min)
        assertEquals(84.0, ticks.max)
    }

    // ---- splitRuns ----

    @Test
    fun weighInsMoreThanSevenDaysApartStartANewRunAndTheGapIsReported() {
        val points = listOf(point(0, 80.0), point(3, 79.8), point(11, 79.0), point(12, 78.9))

        val split = ChartMath.splitRuns(points)

        assertEquals(listOf(2, 2), split.runs.map { it.size })
        val gap = split.gaps.single()
        assertEquals(day(3), gap.from)
        assertEquals(day(11), gap.to)
        assertEquals(7, gap.days) // days without a weigh-in between the 3rd and the 11th
    }

    @Test
    fun exactlySevenDaysApartStaysOneRun() {
        val split = ChartMath.splitRuns(listOf(point(0, 80.0), point(7, 79.5)))

        assertEquals(1, split.runs.size)
        assertTrue(split.gaps.isEmpty())
    }

    @Test
    fun noPointsGiveNoRuns() {
        val split = ChartMath.splitRuns(emptyList())

        assertTrue(split.runs.isEmpty() && split.gaps.isEmpty())
    }

    @Test
    fun theTrendLineKeepsItsFullHistoryValuesInsideEachRun() {
        val points = listOf(point(0, 80.0, 80.0), point(1, 79.0, 79.9), point(20, 81.0, 80.2))

        val split = ChartMath.splitRuns(points)

        assertEquals(listOf(80.0, 79.9), split.runs[0].map { it.trendKg })
        assertEquals(listOf(80.2), split.runs[1].map { it.trendKg })
    }

    @Test
    fun theChangeCountsInsideTheCurrentRunOnly() {
        val run = listOf(point(11, 79.0, 80.4), point(12, 78.9, 80.1))

        val change = assertIs<TrendChange.Since>(ChartMath.changeInCurrentRun(run))

        assertEquals(-0.3, change.deltaKg, 1e-9)
        assertEquals(day(11), change.since)
    }

    @Test
    fun aSinglePointRunRestartsTheTrend() {
        val change = assertIs<TrendChange.Restarted>(ChartMath.changeInCurrentRun(listOf(point(30, 79.0))))

        assertEquals(day(30), change.since)
    }

    @Test
    fun noRunMeansNoChange() {
        assertEquals(TrendChange.None, ChartMath.changeInCurrentRun(null))
        assertEquals(TrendChange.None, ChartMath.changeInCurrentRun(emptyList()))
    }

    // ---- weeklyAggregate ----

    @Test
    fun daysAreAveragedPerIsoWeekOverDaysWithDataOnly() {
        val days =
            listOf(
                intake(0, 2000), // Monday
                intake(1, 1000),
                intake(2, null),
                intake(7, 1800), // next Monday
                intake(8, null),
            )

        val weeks = ChartMath.weeklyAggregate(days)

        assertEquals(listOf(day(0), day(7)), weeks.map { it.weekStart })
        assertEquals(1500.0, weeks[0].avgKcal)
        assertEquals(2, weeks[0].daysLogged)
        assertEquals(1800.0, weeks[1].avgKcal)
    }

    @Test
    fun aWeekWithoutDataIsAGapAndTheCurrentWeekIsFlagged() {
        val days =
            listOf(intake(0, null), intake(1, null), intake(7, 1500), intake(8, 1700, today = true))

        val weeks = ChartMath.weeklyAggregate(days)

        assertNull(weeks[0].avgKcal)
        assertEquals(0, weeks[0].daysLogged)
        assertEquals(listOf(false, true), weeks.map { it.isCurrent })
        assertEquals(1500.0, weeks[1].avgKcal) // today (1700) is unfinished and stays out of the mean
    }

    @Test
    fun aWeekWhoseOnlyDayWithFoodIsTodayIsStillDrawnAndFlaggedCurrent() {
        val week = ChartMath.weeklyAggregate(listOf(intake(0, null), intake(1, 640, today = true))).single()

        assertEquals(640.0, week.avgKcal)
        assertTrue(week.isCurrent)
    }

    @Test
    fun theWeeklyMeanKeepsTheFractionOfAKilocalorie() {
        val week = ChartMath.weeklyAggregate(listOf(intake(0, 2000), intake(1, 2001))).single()

        assertEquals(2000.5, week.avgKcal)
    }

    @Test
    fun implausibleDaysDoNotSkewTheWeeklyAverage() {
        val days = listOf(intake(0, 2000), intake(1, 40_000, outlier = true))

        assertEquals(2000.0, ChartMath.weeklyAggregate(days).single().avgKcal)
    }

    @Test
    fun theWeeklyTargetIsTheNormInForceAtTheEndOfTheWeek() {
        val days = listOf(intake(0, 2000, target = 2000), intake(6, 2000, target = 2100))

        assertEquals(2100, ChartMath.weeklyAggregate(days).single().targetKcal)
    }

    // ---- intakeAxis ----

    @Test
    fun theTopIsTheLargerOfTheNormAndTheLargestOrdinaryDayPlusTenPercentRoundedUpToFiveHundred() {
        val axis = ChartMath.intakeAxis(listOf(1800, 2200, null, 2600), normKcal = 2050)

        // max(2050, 2600) * 1.1 = 2860 -> 3000
        assertEquals(3000, axis.yMaxKcal)
        assertTrue(axis.clipped.isEmpty())
    }

    @Test
    fun theNormAloneCanSetTheTop() {
        assertEquals(2500, ChartMath.intakeAxis(listOf(1200, 1500), normKcal = 2050).yMaxKcal) // 2255 -> 2500
    }

    @Test
    fun aHugeDayIsClippedAndLabelledInsteadOfStretchingTheAxis() {
        val values = List(20) { 1800 + it * 20 } + listOf(9000)

        val axis = ChartMath.intakeAxis(values, normKcal = 2050)

        assertEquals(2500, axis.yMaxKcal) // largest ordinary 2180 * 1.1 = 2398 -> 2500
        val clipped = axis.clipped.single()
        assertEquals(20, clipped.index)
        assertEquals(9000, clipped.valueKcal)
        assertTrue(clipped.labelled)
    }

    @Test
    fun atMostTwoClippedDaysGetALabel() {
        val values = List(100) { 1900 } + listOf(9000, 8000, 7000)

        val axis = ChartMath.intakeAxis(values, normKcal = 2000)

        assertEquals(3, axis.clipped.size)
        assertEquals(listOf(9000, 8000), axis.clipped.filter { it.labelled }.map { it.valueKcal })
    }

    @Test
    fun withoutDataTheAxisStillHasATopFromTheNorm() {
        val axis = ChartMath.intakeAxis(listOf(null, null), normKcal = 2050)

        assertEquals(2500, axis.yMaxKcal)
        assertEquals(0, axis.ticks.first())
    }

    @Test
    fun withoutDataAndNormTheAxisIsTheMinimum() {
        assertEquals(500, ChartMath.intakeAxis(emptyList(), normKcal = null).yMaxKcal)
    }

    // ---- targetPlacement ----

    @Test
    fun aTargetNearTheRangeIsDrawnAndStretchesTheAxis() {
        // Range 80..84 (4 kg): a target 2 kg below is within a quarter of the range plus the 2 kg minimum span.
        val placement = assertIs<TargetPlacement.Line>(ChartMath.targetPlacement(79.5, 80.0, 84.0))

        assertEquals(79.5, placement.axisMinKg)
        assertEquals(84.0, placement.axisMaxKg)
    }

    @Test
    fun aFarTargetBecomesAnEdgeMarkerInTheRightDirection() {
        assertEquals(TargetPlacement.Edge(above = false), ChartMath.targetPlacement(70.0, 80.0, 82.0))
        assertEquals(TargetPlacement.Edge(above = true), ChartMath.targetPlacement(95.0, 80.0, 82.0))
    }

    @Test
    fun theTargetInsideTheRangeIsAlwaysALine() {
        val placement = assertIs<TargetPlacement.Line>(ChartMath.targetPlacement(81.0, 80.0, 82.0))

        assertEquals(80.0, placement.axisMinKg)
        assertEquals(82.0, placement.axisMaxKg)
    }
}

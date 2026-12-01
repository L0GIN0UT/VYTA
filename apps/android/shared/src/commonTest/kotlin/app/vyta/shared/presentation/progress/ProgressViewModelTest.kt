@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.progress

import app.cash.turbine.test
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.MutableClock
import app.vyta.shared.presentation.installTestMain
import app.vyta.shared.presentation.removeTestMain
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.ObserveIntakeSeries
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.WeightEntry
import app.vyta.shared.weight.WeightTrendSeries
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProgressViewModelTest {
    private val clock = MutableClock()
    private val goals = FakeGoals()
    private val weights = FakeWeights(clock)
    private val intake = FakeIntake()

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun TestScope.viewModel(): ProgressViewModel {
        val viewModel =
            ProgressViewModel(
                ObserveWeights(weights),
                ObserveIntakeSeries(intake, goals, clock),
                goals,
                clock,
                UnconfinedTestDispatcher(testScheduler),
            )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        return viewModel
    }

    /** Daily weigh-ins for the last [days] days ending today, falling 0,05 kg a day from 82. */
    private fun dailyWeights(days: Int) =
        weights.seed(*(0 until days).map { i -> day(i - days + 1) to 82.0 - 0.05 * i }.toTypedArray())

    private fun TestScope.series(vm: ProgressViewModel) = assertIs<WeightChartUi.Series>(vm.state.value.weight)

    @Test
    fun startsOnThirtyDaysAndWorksFromLocalDataOnly() =
        runTest {
            dailyWeights(40)
            val vm = viewModel()

            assertEquals(ProgressRange.MONTH, vm.state.value.range)
            assertFalse(vm.state.value.loading)
            assertEquals(30, series(vm).points.size)
        }

    @Test
    fun withoutWeighInsTheChartIsEmptyAndOnlySuggestsTheProfileWeight() =
        runTest {
            goals.profile.value = aProfile(80.5)
            val vm = viewModel()

            assertEquals(WeightChartUi.Empty(80.5), vm.state.value.weight)
            // Nothing is saved automatically: the suggestion stays a suggestion.
            assertEquals(0, weights.upserts)
            assertTrue(weights.entries.value.isEmpty())
        }

    @Test
    fun theTrendEqualsTheDomainSeriesOfTheWholeHistory() =
        runTest {
            dailyWeights(120)
            val vm = viewModel()

            val expected = WeightTrendSeries.of(weights.entries.value).associate { it.date to it.trendKg }
            series(vm).points.forEach { assertEquals(expected.getValue(it.date), it.trendKg, 1e-12) }
        }

    @Test
    fun changingTheRangeNeverRecomputesTheTrendFromTheRangeStart() =
        runTest {
            dailyWeights(120)
            val vm = viewModel()
            val inMonth = series(vm).points.associate { it.date to it.trendKg }

            vm.onEvent(ProgressEvent.SelectRange(ProgressRange.WEEK))
            val inWeek = series(vm)

            assertEquals(7, inWeek.points.size)
            inWeek.points.forEach { assertEquals(inMonth.getValue(it.date), it.trendKg, 1e-12) }
            // A trend restarted at the week start would equal the first weight of the week.
            assertTrue(inWeek.points.first().trendKg != inWeek.points.first().weightKg)
        }

    @Test
    fun weighInsMoreThanAWeekApartSplitTheRunsAndExposeTheGap() =
        runTest {
            weights.seed(day(-25) to 81.0, day(-24) to 80.9, day(-10) to 80.0, day(-9) to 79.9)
            val vm = viewModel()

            val s = series(vm)

            assertEquals(2, s.runs.size)
            assertEquals(13, s.gaps.single().days) // days without a weigh-in between the two
            assertEquals(day(-9), s.latest.date)
        }

    @Test
    fun theChangeLineCountsInsideTheCurrentRunOnly() =
        runTest {
            weights.seed(day(-25) to 81.0, day(-24) to 80.9, day(-10) to 80.0, day(-9) to 79.0)
            val vm = viewModel()

            val change = assertIs<TrendChange.Since>(series(vm).change)

            assertEquals(day(-10), change.since)
            assertTrue(change.deltaKg < 0.0)
        }

    @Test
    fun aSingleWeighInIsADotAndNoneInTheRangeIsReportedAsSuch() =
        runTest {
            weights.seed(day(-60) to 81.0)
            val vm = viewModel()
            assertIs<WeightChartUi.OutOfRange>(vm.state.value.weight)

            weights.seed(day(-60) to 81.0, day(-2) to 80.0)
            assertIs<WeightChartUi.Single>(vm.state.value.weight)
        }

    @Test
    fun theTargetIsALineWhenCloseAndAnEdgeMarkerWhenFar() =
        runTest {
            dailyWeights(30) // 80,55 .. 82: a goal 0,25 kg below is within the margin
            goals.plans.value = listOf(planOf(day(-60), 2100, target = 80.3))
            val vm = viewModel()
            assertIs<TargetPlacement.Line>(series(vm).target?.placement)

            goals.plans.value = listOf(planOf(day(-60), 2100, target = 65.0))
            assertEquals(TargetPlacement.Edge(above = false), series(vm).target?.placement)

            goals.plans.value = listOf(planOf(day(-60), 2100, target = null))
            assertNull(series(vm).target)
        }

    @Test
    fun intakeBarsAreDailyForSevenAndThirtyDaysAndWeeklyForNinetyAndAll() =
        runTest {
            goals.plans.value = listOf(planOf(day(-200), 2000))
            intake.set(day(-1), 1800.0)
            val vm = viewModel()

            listOf(ProgressRange.WEEK, ProgressRange.MONTH).forEach {
                vm.onEvent(ProgressEvent.SelectRange(it))
                assertIs<IntakeChartUi.Daily>(vm.state.value.intake)
            }
            listOf(ProgressRange.QUARTER, ProgressRange.ALL).forEach {
                vm.onEvent(ProgressEvent.SelectRange(it))
                assertIs<IntakeChartUi.Weekly>(vm.state.value.intake)
            }
        }

    @Test
    fun daysWithoutFoodAreGapsAndTodayIsFlagged() =
        runTest {
            goals.plans.value = listOf(planOf(day(-60), 2000))
            intake.set(day(-1), 1800.0)
            intake.set(day(-3), 2200.0)
            val vm = viewModel()
            vm.onEvent(ProgressEvent.SelectRange(ProgressRange.WEEK))

            val daily = assertIs<IntakeChartUi.Daily>(vm.state.value.intake)

            assertEquals(7, daily.days.size)
            assertEquals(2, daily.loggedDays)
            assertEquals(2000.0, daily.avgKcal)
            assertNull(daily.days.first { it.date == day(-2) }.eatenKcal)
            assertEquals(listOf(day(0)), daily.days.filter { it.isToday }.map { it.date })
            assertEquals(2000, daily.normKcal)
        }

    @Test
    fun noConfirmedFoodMeansAnEmptyIntakeChart() =
        runTest {
            goals.plans.value = listOf(planOf(day(-60), 2000))
            val vm = viewModel()

            assertEquals(IntakeChartUi.Empty, vm.state.value.intake)
        }

    @Test
    fun theHistoryListsTheLatestFiveAndOffersAllOnlyBeyondFive() =
        runTest {
            weights.seed(*(0 until 5).map { day(-it) to 80.0 + it * 0.1 }.toTypedArray())
            val vm = viewModel()
            assertEquals(5, vm.state.value.history.rows.size)
            assertFalse(vm.state.value.history.showAllRow)

            weights.seed(*(0 until 8).map { day(-it) to 80.0 + it * 0.1 }.toTypedArray())
            val history = vm.state.value.history
            assertEquals(5, history.rows.size)
            assertEquals(8, history.total)
            assertTrue(history.showAllRow)
            assertEquals(day(0), history.rows.first().date)
            assertEquals(-0.1, history.rows.first().deltaKg)
        }

    @Test
    fun theTableAlternativeTogglesAndExpandsInline() =
        runTest {
            dailyWeights(10)
            val vm = viewModel()
            assertFalse(vm.state.value.weightTable.shown)

            vm.onEvent(ProgressEvent.ToggleTable(ProgressTable.WEIGHT))
            vm.onEvent(ProgressEvent.ExpandTable(ProgressTable.WEIGHT))
            assertTrue(vm.state.value.weightTable.shown)
            assertTrue(vm.state.value.weightTable.expanded)
            assertEquals(10, series(vm).tableRows.size)
            assertEquals(day(0), series(vm).tableRows.first().date)

            vm.onEvent(ProgressEvent.CollapseTable(ProgressTable.WEIGHT))
            assertTrue(vm.state.value.weightTable.shown)
            assertFalse(vm.state.value.weightTable.expanded)

            vm.onEvent(ProgressEvent.ToggleTable(ProgressTable.WEIGHT))
            assertFalse(vm.state.value.weightTable.shown)
            assertFalse(vm.state.value.weightTable.expanded)
        }

    @Test
    fun todayIsLeftOutOfTheAverageAndAnAllOutlierPeriodHasNoAverage() =
        runTest {
            goals.plans.value = listOf(planOf(day(-60), 2000))
            intake.set(day(-1), 1800.0)
            intake.set(day(0), 500.0)
            val vm = viewModel()
            vm.onEvent(ProgressEvent.SelectRange(ProgressRange.WEEK))

            val daily = assertIs<IntakeChartUi.Daily>(vm.state.value.intake)

            assertEquals(1800.0, daily.avgKcal)
            assertEquals(1, daily.loggedDays)

            intake.set(day(-1), 16_000.0)
            val onlyOutlier = assertIs<IntakeChartUi.Daily>(vm.state.value.intake)
            assertNull(onlyOutlier.avgKcal)
        }

    @Test
    fun openingTheWeighInSheetIsAnEffectWithTheDay() =
        runTest {
            val vm = viewModel()
            vm.effects.test {
                vm.onEvent(ProgressEvent.OpenWeighIn(null))
                assertEquals(ProgressEffect.ShowWeighIn(null), awaitItem())
                vm.onEvent(ProgressEvent.OpenWeighIn(day(-3)))
                assertEquals(ProgressEffect.ShowWeighIn(day(-3)), awaitItem())
            }
        }

    @Test
    fun undoingADeleteRestoresTheExactOldValue() =
        runTest {
            val result = UndoWeighInDelete(LogWeight(weights, clock))(WeighInUndo(day(-1), 79.7))

            assertIs<DomainResult.Success<*>>(result)
            assertEquals(listOf(WeightEntry(day(-1), 79.7, clock.millis, clock.millis)), weights.entries.value)
        }

    @Test
    fun aFailedUndoIsAFailureNotACrash() =
        runTest {
            // A date in the future is refused by the weigh-in rules.
            val result = UndoWeighInDelete(LogWeight(weights, clock))(WeighInUndo(day(3), 79.7))

            assertIs<DomainResult.Failure>(result)
        }

    @Test
    fun noStateEverPairsTheNewPeriodWithTheOldPeriodsPoints() =
        runTest {
            dailyWeights(120)
            val vm = viewModel()
            vm.onEvent(ProgressEvent.SelectRange(ProgressRange.QUARTER))
            val seen = mutableListOf<ProgressUiState>()
            vm.state.test {
                vm.onEvent(ProgressEvent.SelectRange(ProgressRange.QUARTER))
                vm.onEvent(ProgressEvent.SelectRange(ProgressRange.WEEK))
                while (seen.none { it.contentRange == ProgressRange.WEEK && it.range == ProgressRange.WEEK }) {
                    seen +=
                        awaitItem()
                }
                cancelAndIgnoreRemainingEvents()
            }
            seen.forEach { state ->
                val from = state.today.minus(DatePeriod(days = checkNotNull(state.contentRange.days) - 1))
                val points = (state.weight as? WeightChartUi.Series)?.points.orEmpty()
                assertTrue(points.all { it.date >= from }, "content of ${state.contentRange} holds points before $from")
            }
        }

    @Test
    fun theScreenFollowsTheDayAtMidnight() =
        runTest {
            goals.plans.value = listOf(planOf(day(-60), 2000))
            intake.set(day(0), 1500.0)
            val vm = viewModel()
            vm.onEvent(ProgressEvent.SelectRange(ProgressRange.WEEK))
            assertEquals(TODAY, vm.state.value.today)

            clock.millis += 24 * 3_600_000L
            advanceTimeBy(13 * 3_600_000L)
            runCurrent()

            val daily = assertIs<IntakeChartUi.Daily>(vm.state.value.intake)
            assertEquals(TODAY.plus(DatePeriod(days = 1)), vm.state.value.today)
            assertEquals(listOf(TODAY.plus(DatePeriod(days = 1))), daily.days.filter { it.isToday }.map { it.date })
        }

    @Test
    fun theCurrentPlanProvidesTheNormForTheAxis() =
        runTest {
            goals.plans.value = listOf(planOf(day(-60), 2050))
            intake.set(day(-1), 900.0)
            val vm = viewModel()

            val daily = assertIs<IntakeChartUi.Daily>(vm.state.value.intake)

            // max(2050, 900) * 1.1 = 2255 -> 2500
            assertEquals(2500, daily.axis.yMaxKcal)
        }
}

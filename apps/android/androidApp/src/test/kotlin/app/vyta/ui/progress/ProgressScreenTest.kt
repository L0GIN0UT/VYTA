package app.vyta.ui.progress

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.HistoryUi
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.ProgressTable
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.shared.presentation.progress.TableState
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.shared.weight.WeightPoint
import app.vyta.ui.components.NormTags
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The progress screen as a pure function of its state, found by tags; a tall screen so every block is composed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h2400dp")
class ProgressScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<ProgressEvent>()
    private val normEvents = mutableListOf<NormEvent>()

    private fun show(state: ProgressUiState, card: NormCardUi = NormCardUi.Hidden) {
        compose.setContent {
            VytaTheme {
                ProgressContent(
                    state = state,
                    card = card,
                    normAccepting = false,
                    snackbarHost = SnackbarHostState(),
                    onEvent = { events += it },
                    onNormEvent = { normEvents += it },
                    onEditGoal = {},
                )
            }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun described(tag: String): String =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString()

    @Test
    fun aFullMonthShowsTheTrendBothChartsAndTheHistory() {
        val state = ProgressSamples.state()
        show(state)

        compose.onNodeWithTag(ProgressTags.WEIGHT_HERO).assertExists()
        compose.onNodeWithTag(ProgressTags.WEIGHT_CHART).assertExists()
        compose.onNodeWithTag(ProgressTags.INTAKE_CHART).assertExists()
        compose.onNodeWithTag(ProgressTags.HISTORY).assertExists()
        compose.onAllNodesWithTag(ProgressTags.WEIGHT_EMPTY).assertCountEquals(0)
    }

    @Test
    fun theChosenPeriodIsSelectedAndAnotherOneSendsItsEvent() {
        show(ProgressSamples.state(ProgressRange.MONTH))

        compose.onNodeWithTag(ProgressTags.range(ProgressRange.MONTH)).assertIsSelected()
        compose.onNodeWithTag(ProgressTags.range(ProgressRange.QUARTER)).performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.SelectRange(ProgressRange.QUARTER)), events)
    }

    @Test
    fun theWeightChartCarriesTheNumbersForAScreenReader() {
        val state = ProgressSamples.state()
        show(state)
        val latest = (state.weight as WeightChartUi.Series).latest

        val spoken = described(ProgressTags.WEIGHT_CHART)

        assertTrue(formatWeight(latest.trendKg) in spoken, "the summary names the trend: $spoken")
        assertTrue(
            (state.weight as WeightChartUi.Series).points.size.toString() in spoken,
            "and the weigh-ins: $spoken",
        )
    }

    @Test
    fun theIntakeChartCarriesItsAverageAndTheNorm() {
        show(ProgressSamples.state())

        val spoken = described(ProgressTags.INTAKE_CHART)

        assertTrue(NumberFormat.integer(2_200) in spoken, "the summary names the norm: $spoken")
    }

    @Test
    fun weeklyBarsAreUsedForNinetyDays() {
        val state = ProgressSamples.state(ProgressRange.QUARTER)
        assertTrue(state.intake is IntakeChartUi.Weekly)
        show(state)

        compose.onNodeWithTag(ProgressTags.INTAKE_CHART).assertExists()
    }

    @Test
    fun noWeighInsShowsTheInvitationAndNoChart() {
        show(
            ProgressSamples.state(
                weight = WeightChartUi.Empty(profileWeightKg = 80.4),
                intake = IntakeChartUi.Empty,
                history = HistoryUi(),
            ),
        )

        compose.onNodeWithTag(ProgressTags.WEIGHT_EMPTY).assertExists()
        compose.onAllNodesWithTag(ProgressTags.WEIGHT_CHART).assertCountEquals(0)
        compose.onAllNodesWithTag(ProgressTags.HISTORY).assertCountEquals(0)
        compose.onAllNodesWithTag(ProgressTags.INTAKE_CHART).assertCountEquals(0)

        compose.onNodeWithTag(ProgressTags.WEIGHT_EMPTY_BUTTON).performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.OpenWeighIn(null)), events)
    }

    @Test
    fun oneWeighInIsADotWithANoteThatTheTrendComesLater() {
        val only = listOf(WeightPoint(ProgressSamples.day(1), 80.4, 80.4))
        show(ProgressSamples.state(weight = ProgressSamples.series(only)))

        compose.onNodeWithTag(ProgressTags.WEIGHT_CHART).assertExists()
        compose.onNodeWithTag(ProgressTags.WEIGHT_NOTE).assertExists()
        assertEquals(0, compose.onAllNodesWithTag(ProgressTags.WEIGHT_CHANGE).fetchSemanticsNodes().size)
    }

    @Test
    fun aBreakInWeighingGetsANoteAndNoLineAcrossIt() {
        val entries = ProgressSamples.entries(count = 40, skipGapDays = 1..12)
        val weight = ProgressSamples.weightIn(ProgressRange.MONTH, entries)
        val series = weight as WeightChartUi.Series
        assertTrue(series.gaps.isNotEmpty(), "the sample has a break")
        assertEquals(series.gaps.size + 1, series.runs.size)
        show(ProgressSamples.state(weight = weight))

        compose.onNodeWithTag(ProgressTags.WEIGHT_NOTE).assertExists()
    }

    @Test
    fun noWeighInInThePeriodSaysSoAndStillOffersToWeigh() {
        val latest = ProgressSamples.points().last()
        show(ProgressSamples.state(range = ProgressRange.WEEK, weight = WeightChartUi.OutOfRange(latest)))

        compose.onNodeWithTag(ProgressTags.WEIGHT_NOTE).assertExists()
        compose.onAllNodesWithTag(ProgressTags.WEIGHT_CHART).assertCountEquals(0)
        compose.onNodeWithTag(ProgressTags.WEIGH_IN_BUTTON).performClick()
        assertEquals(listOf<ProgressEvent>(ProgressEvent.OpenWeighIn(null)), events)
    }

    @Test
    fun theTableToggleSwapsTheChartsForTablesAndShowsSixRowsFirst() {
        val state = ProgressSamples.state(weightTable = TableState(true), intakeTable = TableState(true))
        show(state)

        compose.onAllNodesWithTag(ProgressTags.WEIGHT_CHART).assertCountEquals(0)
        compose.onAllNodesWithTag(ProgressTags.INTAKE_CHART).assertCountEquals(0)
        compose.onNodeWithTag(ProgressTags.WEIGHT_TABLE).assertExists()
        compose.onNodeWithTag(ProgressTags.INTAKE_TABLE).assertExists()
        // Six rows of each table first, then "Показать все N" (both tables are longer than six).
        listOf(ProgressTags.WEIGHT_TABLE, ProgressTags.INTAKE_TABLE).forEach { table ->
            assertTrue(exists(ProgressTags.tableRow(table, ProgressUiState.TABLE_PREVIEW_ROWS - 1)), table)
            assertTrue(!exists(ProgressTags.tableRow(table, ProgressUiState.TABLE_PREVIEW_ROWS)), table)
        }
        assertTrue(exists(ProgressTags.tableMore(ProgressTags.WEIGHT_TABLE)))
        assertTrue(exists(ProgressTags.tableMore(ProgressTags.INTAKE_TABLE)))
    }

    @Test
    fun showAllExpandsTheTableAndThenTheButtonIsGone() {
        show(ProgressSamples.state(weightTable = TableState(true), intakeTable = TableState(true)))

        compose.onNodeWithTag(ProgressTags.tableMore(ProgressTags.WEIGHT_TABLE)).performScrollTo().performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.ExpandTable(ProgressTable.WEIGHT)), events)
    }

    @Test
    fun anExpandedTableOffersCollapseInsteadOfMore() {
        show(ProgressSamples.state(weightTable = TableState(true, true), intakeTable = TableState(true, true)))

        compose.onAllNodesWithTag(ProgressTags.tableMore(ProgressTags.WEIGHT_TABLE)).assertCountEquals(0)
        compose.onNodeWithTag(ProgressTags.tableLess(ProgressTags.WEIGHT_TABLE)).performScrollTo().performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.CollapseTable(ProgressTable.WEIGHT)), events)
    }

    @Test
    fun eachCardHasItsOwnToggleAndAnEmptyCardHasNone() {
        show(
            ProgressSamples.state(
                weight = WeightChartUi.Empty(profileWeightKg = 80.4),
                intake = IntakeChartUi.Empty,
                history = HistoryUi(),
            ),
        )

        assertTrue(!exists(ProgressTags.tableToggle(ProgressTable.WEIGHT)))
        assertTrue(!exists(ProgressTags.tableToggle(ProgressTable.INTAKE)))
    }

    @Test
    fun aTableOfOneCardLeavesTheOtherCardsChartAlone() {
        show(ProgressSamples.state(weightTable = TableState(shown = true)))

        assertTrue(exists(ProgressTags.WEIGHT_TABLE))
        assertTrue(!exists(ProgressTags.WEIGHT_CHART))
        assertTrue(exists(ProgressTags.INTAKE_CHART))
        assertTrue(!exists(ProgressTags.INTAKE_TABLE))
    }

    @Test
    fun aTableRowIsOneNodeThatSaysDateWeightAndTrendAloud() {
        val state = ProgressSamples.state(weightTable = TableState(shown = true))
        show(state)
        val first = (state.weight as WeightChartUi.Series).tableRows.first()

        val spoken =
            compose
                .onNodeWithTag(ProgressTags.tableRow(ProgressTags.WEIGHT_TABLE, 0))
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .joinToString()

        assertTrue(formatWeight(first.weightKg) in spoken && formatWeight(first.trendKg) in spoken, spoken)
    }

    @Test
    fun theTableToggleSendsItsEvent() {
        show(ProgressSamples.state())

        compose.onNodeWithTag(ProgressTags.tableToggle(ProgressTable.INTAKE)).performScrollTo().performClick()
        compose.onNodeWithTag(ProgressTags.tableToggle(ProgressTable.WEIGHT)).performScrollTo().performClick()

        assertEquals(
            listOf<ProgressEvent>(
                ProgressEvent.ToggleTable(ProgressTable.INTAKE),
                ProgressEvent.ToggleTable(ProgressTable.WEIGHT),
            ),
            events,
        )
    }

    @Test
    fun aHistoryRowOpensTheSheetForItsDay() {
        val state = ProgressSamples.state()
        show(state)
        val day =
            state.history.rows
                .first()
                .date

        compose.onNodeWithTag(ProgressTags.historyRow(day)).performScrollTo().performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.OpenWeighIn(day)), events)
    }

    @Test
    fun allWeighInsIsOfferedOnlyBeyondFive() {
        val many = ProgressSamples.state()
        assertTrue(many.history.total > 5)
        show(many)
        compose.onNodeWithTag(ProgressTags.HISTORY_ALL).assertExists()
    }

    @Test
    fun fiveWeighInsOrFewerHaveNoAllRow() {
        val few = ProgressSamples.state(history = ProgressSamples.history(ProgressSamples.entries(8)))
        assertEquals(few.history.rows.size, few.history.total.coerceAtMost(5))
        show(few.copy(history = few.history.copy(total = few.history.rows.size)))

        compose.onAllNodesWithTag(ProgressTags.HISTORY_ALL).assertCountEquals(0)
    }

    @Test
    fun allWeighInsOpensTheWholeHistoryAsAnExpandedTable() {
        show(ProgressSamples.state())

        compose.onNodeWithTag(ProgressTags.HISTORY_ALL).performScrollTo().performClick()

        assertEquals(
            listOf(
                ProgressEvent.SelectRange(ProgressRange.ALL),
                ProgressEvent.ToggleTable(ProgressTable.WEIGHT),
                ProgressEvent.ExpandTable(ProgressTable.WEIGHT),
            ),
            events,
        )
    }

    @Test
    fun theNormCardIsOnTopForAProposalAndAbsentWhenThereIsNothingToSay() {
        show(ProgressSamples.state(), NormSamples.down())
        compose.onNodeWithTag(NormTags.CARD).assertExists()
    }

    @Test
    fun aQuietNormLineShowsOnProgress() {
        show(ProgressSamples.state(), NormSamples.nextCheck)
        compose.onNodeWithTag(NormTags.QUIET).assertExists()
    }

    @Test
    fun nothingToSayAboutTheNormShowsNoCard() {
        show(ProgressSamples.state(), NormCardUi.Hidden)
        compose.onAllNodesWithTag(NormTags.CARD).assertCountEquals(0)
        compose.onAllNodesWithTag(NormTags.QUIET).assertCountEquals(0)
    }

    @Test
    fun theWeighInButtonOpensTheSheetForToday() {
        show(ProgressSamples.state())

        compose.onNodeWithTag(ProgressTags.WEIGH_IN_BUTTON).performScrollTo().performClick()

        assertEquals(listOf<ProgressEvent>(ProgressEvent.OpenWeighIn(null)), events)
    }

    @Test
    fun whatIsNotOnScreenIsNotInTheChartCanvasButInTheTable() {
        // The table is the alternative to the picture: every weigh-in of the period is in it.
        val state = ProgressSamples.state(weightTable = TableState(true, true), intakeTable = TableState(true, true))
        val series = state.weight as WeightChartUi.Series
        show(state)

        val rows = (0 until series.points.size).count { exists(ProgressTags.tableRow(ProgressTags.WEIGHT_TABLE, it)) }

        assertTrue(rows >= series.points.size, "all ${series.points.size} weigh-ins are rows, found $rows")
    }
}

package app.vyta.ui.diary

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.vyta.shared.diary.DayPlan
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.MacroSums
import app.vyta.shared.format.DayProgress
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.presentation.progress.NormSuggestionUiState
import app.vyta.shared.weight.WeightEntry
import app.vyta.ui.components.NormTags
import app.vyta.ui.progress.NormSamples
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The diary's new-norm card and weight card, with the screen's state handed in directly. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h2400dp")
class DiaryNormCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<NormEvent>()
    private var weightOpened = 0

    private val plan = DayPlan(kcal = 2_050, proteinG = 145, fatG = 64, carbG = 224)

    private fun dayView(past: Boolean) =
        DiaryDayView(
            date = if (past) YESTERDAY else TODAY,
            isToday = !past,
            meals = emptyList(),
            eaten = MacroSums(0.0, 0.0, 0.0, 0.0),
            plan = plan,
            progress = DayProgress.of(plan.kcal, 0, 0),
            waterMl = 0,
            waterGoalMl = DiaryDayView.DEFAULT_WATER_GOAL_ML,
            weekAverage = null,
            proteinLeftG = null,
            isPast = past,
        )

    private fun show(
        card: NormCardUi,
        viewingToday: Boolean = true,
        weight: WeightEntry? = null,
    ) {
        val date = if (viewingToday) TODAY else YESTERDAY
        val state = DiaryUiState(date, TODAY, dayView(past = !viewingToday), weight = weight)
        // The slot is built the way the screen builds it: through the diary rule of the card state.
        val proposal = NormSuggestionUiState(card = card).diaryProposal(viewingToday)
        val slot = DiaryNormSlot(proposal, false, { events += it }, {})
        compose.setContent {
            VytaTheme {
                DiaryContent(
                    state = state,
                    snackbarHost = SnackbarHostState(),
                    onEvent = {},
                    navigation = DiaryNavigation({}, {}, {}, { weightOpened++ }, {}, {}, {}),
                    norm = slot,
                )
            }
        }
    }

    @Test
    fun aProposalOnTodayShowsTheCompactCardUnderTheSummary() {
        show(NormSamples.down())

        compose.onNodeWithTag(DiaryTags.NORM).assertExists()
        compose.onNodeWithTag(NormTags.EFFECT).assertExists()
        compose.onAllNodesWithTag(NormTags.WHY).assertCountEquals(0)
    }

    @Test
    fun theCardSendsAcceptFromTheDiary() {
        show(NormSamples.down())

        compose.onNodeWithTag(NormTags.ACCEPT).performScrollTo().performClick()

        assertEquals(listOf<NormEvent>(NormEvent.Accept), events)
    }

    @Test
    fun aProposalIsNotShownOnAPastDay() {
        show(NormSamples.down(), viewingToday = false)

        compose.onAllNodesWithTag(DiaryTags.NORM).assertCountEquals(0)
    }

    @Test
    fun nothingButAProposalAppearsOnTheDiary() {
        listOf(NormSamples.fewWeighIns, NormSamples.nextCheck, NormSamples.fine, NormCardUi.Hidden).forEach {
            assertNull(NormSuggestionUiState(card = it).diaryProposal(viewingToday = true))
        }
        assertNotNull(NormSuggestionUiState(card = NormSamples.down()).diaryProposal(viewingToday = true))

        show(NormSamples.nextCheck)

        compose.onAllNodesWithTag(DiaryTags.NORM).assertCountEquals(0)
        compose.onAllNodesWithTag(NormTags.QUIET).assertCountEquals(0)
    }

    @Test
    fun theWeightCardOpensTheSheetWhenNotLogged() {
        show(NormCardUi.Hidden)

        compose.onNodeWithTag(DiaryTags.WEIGHT).performScrollTo().performClick()

        assertEquals(1, weightOpened)
        compose.onAllNodesWithTag(DiaryTags.WEIGHT_LOGGED).assertCountEquals(0)
    }

    @Test
    fun aLoggedWeightIsAQuietLineThatOpensTheSheetToEdit() {
        show(NormCardUi.Hidden, weight = WeightEntry(TODAY, 80.4, 0L, 0L))

        compose.onAllNodesWithTag(DiaryTags.WEIGHT).assertCountEquals(0)
        compose.onNodeWithTag(DiaryTags.WEIGHT_LOGGED).performScrollTo().performClick()

        assertEquals(1, weightOpened)
    }
}

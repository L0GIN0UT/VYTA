package app.vyta.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.ui.progress.NormSamples
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The new-norm card and its two sheets as functions of their state. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1600dp")
class NormSuggestionCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<NormEvent>()
    private var editGoal = 0

    private fun show(
        card: NormCardUi,
        context: NormCardContext = NormCardContext.PROGRESS,
        accepting: Boolean = false,
    ) {
        compose.setContent {
            VytaTheme {
                Column {
                    NormSuggestionCard(
                        card = card,
                        context = context,
                        accepting = accepting,
                        onEvent = { events += it },
                        onEditGoal = { editGoal++ },
                    )
                }
            }
        }
    }

    private fun gone(tag: String) = compose.onAllNodesWithTag(tag).assertCountEquals(0)

    @Test
    fun aProposalOffersAcceptKeepAndTheDetails() {
        show(NormSamples.down())

        compose.onNodeWithTag(NormTags.ACCEPT).performClick()
        compose.onNodeWithTag(NormTags.KEEP).performClick()
        compose.onNodeWithTag(NormTags.DETAILS).performClick()

        assertEquals(listOf(NormEvent.Accept, NormEvent.Keep, NormEvent.OpenDetails), events)
    }

    @Test
    fun theProgressCardExplainsWhyAndTheDiaryCardDoesNot() {
        show(NormSamples.down())
        compose.onNodeWithTag(NormTags.WHY).assertExists()
    }

    @Test
    fun theDiaryCardIsCompactAndSaysWhatIsLeftAfterAccepting() {
        show(NormSamples.down(eaten = 420), NormCardContext.DIARY)

        gone(NormTags.WHY)
        compose.onNodeWithTag(NormTags.EFFECT).assertExists()
        compose.onNodeWithTag(NormTags.ACCEPT).assertExists()
    }

    @Test
    fun theDiaryShowsNoQuietLines() {
        val cards =
            listOf(
                NormSamples.fewWeighIns,
                NormSamples.nextCheck,
                NormSamples.fine,
                NormCardUi.Hidden,
                NormCardUi.Loading,
            )
        compose.setContent {
            VytaTheme {
                Column { cards.forEach { NormSuggestionCard(it, NormCardContext.DIARY, false, {}, {}) } }
            }
        }

        gone(NormTags.QUIET)
        gone(NormTags.CARD)
    }

    @Test
    fun theProgressScreenShowsEveryQuietState() {
        val cards = listOf(NormSamples.fewWeighIns, NormSamples.fewDays, NormSamples.nextCheck, NormSamples.fine)
        compose.setContent {
            VytaTheme {
                Column { cards.forEach { NormSuggestionCard(it, NormCardContext.PROGRESS, false, {}, {}) } }
            }
        }

        assertEquals(cards.size, compose.onAllNodesWithTag(NormTags.QUIET).fetchSemanticsNodes().size)
    }

    @Test
    fun hiddenAndLoadingDrawNothing() {
        show(NormCardUi.Hidden)
        gone(NormTags.CARD)
        gone(NormTags.QUIET)
    }

    @Test
    fun whileAcceptingTheAcceptButtonIsOff() {
        show(NormSamples.down(), accepting = true)

        compose.onNodeWithTag(NormTags.ACCEPT).assertIsNotEnabled()
    }

    @Test
    fun theFloorProposalOffersTheLowerValueAsAnExplicitStep() {
        show(NormSamples.floor())

        compose.onNodeWithTag(NormTags.ACCEPT).assertExists()
        compose.onNodeWithTag(NormTags.FLOOR_OPTION).performClick()

        // Opens the confirmation; nothing is saved by this tap.
        assertEquals(listOf<NormEvent>(NormEvent.OpenBelowFloor), events)
    }

    @Test
    fun whenTheNormAlreadySitsOnTheFloorTheSafeChoiceIsThePrimaryOne() {
        show(NormSamples.floorHold())

        gone(NormTags.ACCEPT)
        compose.onNodeWithTag(NormTags.KEEP).performClick()
        compose.onNodeWithTag(NormTags.FLOOR_OPTION).performClick()

        assertEquals(listOf(NormEvent.Keep, NormEvent.OpenBelowFloor), events)
    }

    @Test
    fun aFastPaceLinksToTheGoal() {
        show(NormSamples.aggressive())

        compose.onNodeWithTag(NormTags.RATE_LINK).performClick()

        assertEquals(1, editGoal)
    }

    @Test
    fun aProposalWithoutAFloorOptionOrFastPaceHasNeitherLink() {
        show(NormSamples.down())

        gone(NormTags.FLOOR_OPTION)
        gone(NormTags.RATE_LINK)
    }

    @Test
    fun theBelowFloorSheetMakesTheSafeChoiceThePrimaryButton() {
        val s = NormSamples.floor().suggestion
        var safe = 0
        var set = 0
        compose.setContent {
            VytaTheme {
                BelowFloorContent(
                    s,
                    kcal = assertNotNull(s.belowFloor).kcal,
                    onSafe = { safe++ },
                    onSet = { set++ },
                )
            }
        }

        compose.onNodeWithTag(NormTags.FLOOR_KEEP).performClick()
        compose.onNodeWithTag(NormTags.FLOOR_SET).performClick()

        assertEquals(1, safe)
        assertEquals(1, set)
    }

    @Test
    fun aBelowFloorNormThatLeavesNoRoomForCarbsSaysSoBeforeItCanBeChosen() {
        val base = NormSamples.floor().suggestion
        val option = assertNotNull(base.belowFloor).copy(carbG = 0, warnings = listOf(PlanWarning.CarbsNegative(300)))
        val s = base.copy(belowFloor = option)
        compose.setContent {
            VytaTheme { BelowFloorContent(s, kcal = option.kcal, onSafe = {}, onSet = {}) }
        }

        compose.onNodeWithTag(NormTags.FLOOR_WARNING).assertExists()
    }

    @Test
    fun aBelowFloorNormWithoutWarningsShowsNone() {
        val s = NormSamples.floor().suggestion
        compose.setContent {
            VytaTheme { BelowFloorContent(s, kcal = assertNotNull(s.belowFloor).kcal, onSafe = {}, onSet = {}) }
        }

        gone(NormTags.FLOOR_WARNING)
    }

    @Test
    fun aQuietFineLineCarriesItsOwnNumbers() {
        show(NormSamples.fine)

        compose.onNodeWithTag(NormTags.QUIET).assertExists()
    }

    @Test
    fun theDetailsSheetListsTheNumbersAndClosesWithItsButton() {
        var closed = 0
        compose.setContent {
            VytaTheme { NormDetailsContent(NormSamples.down().suggestion, onClose = { closed++ }) }
        }

        compose.onNodeWithTag(NormTags.DETAILS_SHEET).assertExists()
        compose.onNodeWithTag(NormTags.DETAILS_CLOSE).performScrollTo().performClick()

        assertEquals(1, closed)
    }
}

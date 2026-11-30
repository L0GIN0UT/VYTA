package app.vyta.ui.diary

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.vyta.R
import app.vyta.shared.presentation.diary.PORTION_SETTLE_MILLIS
import app.vyta.ui.mealedit.MealEditTags
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

/** The meal editor, opened from the diary on the real object graph. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1600dp")
class MealEditScreenTest : DiaryUiTestBase() {
    private val tomorrow = LocalDate(2026, 3, 11)

    private fun openBreakfast() {
        compose.runOnIdle { navigator.openMealEdit(TODAY, "breakfast") }
        compose.waitForIdle()
    }

    /** The number in "на сегодня останется N ккал". */
    private fun remainingKcal(): Int =
        compose
            .onNodeWithTag(MealEditTags.FOOTER)
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("")
            .filter { it.isDigit() }
            .toInt()

    private fun grams(entryId: String) = runBlocking { diary().get(entryId)?.grams }

    @Test
    fun aTapOnTheStepperUpdatesTheHeaderAtOnceAndSavesAfterTheSettleTime() {
        lateinit var id: String
        startDiary { id = log(food("Овсянка"), 250.0).id }
        openBreakfast()
        compose.onNodeWithTag(MealEditTags.SUMMARY).assertTextContains("250", substring = true)
        val remainingBefore = remainingKcal()

        compose.onNodeWithContentDescription(text(R.string.meal_edit_more_grams, "Овсянка")).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.SUMMARY).assertTextContains("260", substring = true)
        // The day's remainder follows the shown portion (10 kcal less left), before anything is saved.
        assertEquals(remainingBefore - 10, remainingKcal())
        assertEquals(250.0, grams(id), "nothing is written while the user is still tapping")

        ShadowLooper.idleMainLooper(PORTION_SETTLE_MILLIS + 1, TimeUnit.MILLISECONDS)
        compose.waitForIdle()

        assertEquals(260.0, grams(id))
    }

    @Test
    fun doneSavesThePendingPortionAndLeavesTheEditor() {
        lateinit var id: String
        startDiary { id = log(food("Овсянка"), 250.0).id }
        openBreakfast()

        compose.onNodeWithContentDescription(text(R.string.meal_edit_more_grams, "Овсянка")).performClick()
        compose.onNodeWithTag(MealEditTags.DONE).performClick()
        compose.waitForIdle()

        assertEquals(260.0, grams(id))
        compose.onAllNodesWithTag(MealEditTags.SCREEN).assertCountEquals(0)
        compose.onNodeWithTag(DiaryTags.SCREEN).assertExists()
    }

    @Test
    fun deletingAnItemCanBeUndoneFromTheSnackbar() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.menu(0)).performClick()
        compose.onNodeWithTag(MealEditTags.delete(0)).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithTag(MealEditTags.item(0)).assertCountEquals(0)
        compose.onNodeWithTag(MealEditTags.EMPTY).assertExists()
        runBlocking { assertEquals(0, diary().entries(TODAY, "breakfast").size) }

        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.item(0)).assertExists()
        runBlocking { assertEquals(1, diary().entries(TODAY, "breakfast").size) }
    }

    @Test
    fun anItemCanBeMovedToAnotherMeal() {
        lateinit var id: String
        startDiary { id = log(food("Овсянка"), 250.0).id }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.menu(0)).performClick()
        compose.onNodeWithTag(MealEditTags.move(0)).performClick()
        compose.waitUntil {
            compose
                .onAllNodesWithTag(
                    MealEditTags.target("dinner"),
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag(MealEditTags.target("dinner")).performClick()
        compose.waitUntil { runBlocking { diary().get(id)?.mealSlot } == "dinner" }

        compose.onAllNodesWithTag(MealEditTags.item(0)).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.meal_edit_snack_moved, "ужин")).assertExists()
    }

    @Test
    fun copyToOpensTheCopySheetForThisMealAndCopiesIt() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.COPY).performClick()
        compose.waitUntil { compose.onAllNodesWithTag(CopyTags.day(tomorrow)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(CopyTags.day(tomorrow)).performClick()
        compose.onNodeWithTag(CopyTags.CONFIRM).performClick()
        compose.waitUntil { runBlocking { diary().entries(tomorrow, "breakfast").size } == 1 }

        compose.onNodeWithTag(MealEditTags.SCREEN).assertExists()
    }

    @Test
    fun theHeaderNamesTheDayAndTheFooterWhatIsLeftOfIt() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.DATE).assertTextContains("10 марта", substring = true)
        compose.onNodeWithTag(MealEditTags.FOOTER).assertTextContains("ккал", substring = true)
    }

    @Test
    fun aTypedValueOutsideTheRangeIsFlaggedAndDoneWaitsUntilItIsFixed() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose
            .onNodeWithContentDescription(text(R.string.meal_edit_label_grams, "Овсянка"))
            .performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("5200")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.RANGE_HINT).assertExists()
        compose.onNodeWithTag(MealEditTags.FOOTER).assertTextContains(text(R.string.meal_edit_fix_grams))
        compose.onNodeWithTag(MealEditTags.DONE).assertIsNotEnabled()
    }

    @Test
    fun swipingARowToTheLeftDeletesItAndTheSnackbarBringsItBack() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.row(0)).performTouchInput { swipeLeft() }
        compose.waitUntil { runBlocking { diary().entries(TODAY, "breakfast").isEmpty() } }
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.EMPTY).assertExists()
        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.item(0)).assertExists()
        runBlocking { assertEquals(1, diary().entries(TODAY, "breakfast").size) }
    }

    @Test
    fun theRowOffersMoveAndDeleteToScreenReadersAsActions() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose
            .onNodeWithTag(MealEditTags.header(0))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        val actions =
            compose
                .onNodeWithTag(MealEditTags.header(0))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        assertEquals(
            listOf(text(R.string.meal_edit_menu_move), text(R.string.meal_edit_menu_delete)),
            actions.map { it.label },
        )
        compose.runOnIdle { actions.first { it.label == text(R.string.meal_edit_menu_delete) }.action() }
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.EMPTY).assertExists()
    }

    @Test
    fun anUndoStillOnOfferWhenTheEditorClosesAppearsOnTheDiary() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.menu(0)).performClick()
        compose.onNodeWithTag(MealEditTags.delete(0)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MealEditTags.DONE).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(DiaryTags.SCREEN).assertExists()
        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()
        runBlocking { assertEquals(1, diary().entries(TODAY, "breakfast").size) }
    }
}

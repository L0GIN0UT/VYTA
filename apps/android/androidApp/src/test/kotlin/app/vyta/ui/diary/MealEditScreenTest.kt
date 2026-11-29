package app.vyta.ui.diary

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    private fun openBreakfast() {
        compose.runOnIdle { navigator.openMealEdit(TODAY, "breakfast") }
        compose.waitForIdle()
    }

    private fun grams(entryId: String) = runBlocking { diary().get(entryId)?.grams }

    @Test
    fun aTapOnTheStepperUpdatesTheHeaderAtOnceAndSavesAfterTheSettleTime() {
        lateinit var id: String
        startDiary { id = log(food("Овсянка"), 250.0).id }
        openBreakfast()
        compose.onNodeWithTag(MealEditTags.SUMMARY).assertTextContains("250", substring = true)

        compose.onNodeWithContentDescription(text(R.string.meal_edit_more_grams, "Овсянка")).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(MealEditTags.SUMMARY).assertTextContains("260", substring = true)
        compose.onNodeWithTag(MealEditTags.TOTAL).assertTextContains("260", substring = true)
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
    }

    @Test
    fun copyingToTomorrowAddsTheMealToTheNextDay() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

        compose.onNodeWithTag(MealEditTags.COPY).performClick()
        compose.waitForIdle()

        runBlocking { assertEquals(1, diary().entries(LocalDate(2026, 3, 11), "breakfast").size) }
        compose.onAllNodesWithTag(MealEditTags.COPY).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.action_undo)).assertExists()
    }

    @Test
    fun anUndoStillOnOfferWhenTheEditorClosesAppearsOnTheDiary() {
        startDiary { log(food("Овсянка"), 250.0) }
        openBreakfast()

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

package app.vyta.ui.progress

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.vyta.R
import app.vyta.shared.common.DomainResult
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.ObserveWeights
import app.vyta.testing.TestApp
import app.vyta.ui.diary.DiaryTags
import app.vyta.ui.diary.DiaryUiTestBase
import app.vyta.ui.diary.TODAY
import app.vyta.ui.diary.YESTERDAY
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Weighing end to end on the real object graph: the tab, the sheet over it and the diary card that opens it too. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h2400dp")
class WeighInJourneyTest : DiaryUiTestBase() {
    private fun stored() = runBlocking { TestApp.get<ObserveWeights>()().first() }

    private fun logWeight(date: LocalDate, kg: Double) =
        runBlocking {
            when (val result = TestApp.get<LogWeight>()(date, kg)) {
                is DomainResult.Success -> Unit
                is DomainResult.Failure -> fail("weight not logged: ${result.error}")
            }
        }

    private fun waitFor(tag: String) {
        compose.waitUntil { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitGone(tag: String) {
        compose.waitUntil { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }
    }

    private fun openProgress() {
        compose.runOnIdle { navigator.openProgress() }
        waitFor(ProgressTags.SCREEN)
    }

    @Test
    fun theFirstWeighInStartsFromTheProfileWeightAndNothingIsSavedUntilSaveIsPressed() {
        startDiary()
        openProgress()
        compose.onNodeWithTag(ProgressTags.WEIGHT_EMPTY).assertExists()

        compose.onNodeWithTag(ProgressTags.WEIGHT_EMPTY_BUTTON).performClick()
        waitFor(WeighInTags.STEPPER)

        assertTrue(stored().isEmpty(), "opening the sheet saves nothing")

        compose.onNodeWithTag(WeighInTags.SAVE).performClick()
        waitGone(WeighInTags.STEPPER)

        val weights = stored()
        assertEquals(1, weights.size)
        assertEquals(TODAY, weights.single().date)
        assertEquals(PROFILE_WEIGHT_KG, weights.single().weightKg)
        waitFor(ProgressTags.WEIGHT_HERO)
    }

    @Test
    fun aHistoryRowOpensTheEditSheetAndADeletedWeighInComesBackWithUndo() {
        startDiary()
        logWeight(YESTERDAY, 80.4)
        logWeight(TODAY, 80.1)
        openProgress()

        compose.onNodeWithTag(ProgressTags.historyRow(YESTERDAY)).performClick()
        waitFor(WeighInTags.DELETE)
        compose.onNodeWithTag(WeighInTags.DATE_FIXED).assertExists()

        compose.onNodeWithTag(WeighInTags.DELETE).performClick()
        waitGone(WeighInTags.DELETE)
        assertEquals(listOf(TODAY), stored().map { it.date })

        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()

        assertEquals(listOf(YESTERDAY, TODAY), stored().map { it.date })
        assertEquals(80.4, stored().first().weightKg, 0.0)
    }

    @Test
    fun savingOverADayThatHasAValueReplacesIt() {
        startDiary()
        logWeight(TODAY, PROFILE_WEIGHT_KG)
        openProgress()

        compose.onNodeWithTag(ProgressTags.historyRow(TODAY)).performClick()
        waitFor(WeighInTags.STEPPER)
        compose.onNodeWithTag(WeighInTags.SAVE).performClick()
        waitGone(WeighInTags.STEPPER)

        assertEquals(1, stored().size)
    }

    @Test
    fun theDiaryWeightCardOpensTheSheetForToday() {
        startDiary()

        compose.onNodeWithTag(DiaryTags.WEIGHT).performClick()
        waitFor(WeighInTags.STEPPER)

        compose.onNodeWithTag(WeighInTags.DATE_TODAY).assertExists()
        assertTrue(stored().isEmpty())
    }

    @Test
    fun aLoggedWeightShowsAsAQuietLineThatOpensTheSheetToEdit() {
        startDiary { TestApp.get<LogWeight>()(TODAY, 80.4) }

        compose.onAllNodesWithTag(DiaryTags.WEIGHT).assertCountEquals(0)
        compose.onNodeWithTag(DiaryTags.WEIGHT_LOGGED).performClick()
        waitFor(WeighInTags.DELETE)

        compose.onNodeWithTag(WeighInTags.DATE_FIXED).assertExists()
    }

    private companion object {
        /** The profile weight of `TestApp.savePlan`. */
        const val PROFILE_WEIGHT_KG = 62.0
    }
}

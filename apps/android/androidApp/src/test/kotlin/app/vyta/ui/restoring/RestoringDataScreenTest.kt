package app.vyta.ui.restoring

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/** What each state of the "restoring data" screen offers and which callback each control calls. */
@RunWith(RobolectricTestRunner::class)
class RestoringDataScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var retries = 0
    private var continues = 0

    private fun show(mode: RestoringDataMode) {
        compose.setContent {
            VytaTheme { RestoringDataScreen(mode, onRetry = { retries++ }, onContinue = { continues++ }) }
        }
    }

    @Test
    fun whileLoadingNothingCanBeChosen() {
        show(RestoringDataMode.Loading)

        compose.onAllNodesWithTag(RestoringDataTags.RETRY).assertCountEquals(0)
        compose.onAllNodesWithTag(RestoringDataTags.CONTINUE).assertCountEquals(0)
    }

    @Test
    fun aSlowLoadOffersOnlyToContinueWithoutSync() {
        show(RestoringDataMode.Slow)

        compose.onAllNodesWithTag(RestoringDataTags.RETRY).assertCountEquals(0)
        compose.onNodeWithTag(RestoringDataTags.CONTINUE).performClick()

        assertEquals(0, retries)
        assertEquals(1, continues)
    }

    private fun retryFirstThenContinue(mode: RestoringDataMode) {
        show(mode)

        compose.onNodeWithTag(RestoringDataTags.RETRY).performClick()
        compose.onNodeWithTag(RestoringDataTags.CONTINUE).performClick()

        assertEquals(1, retries)
        assertEquals(1, continues)
    }

    @Test
    fun offlineOffersRetryFirstAndContinueSecond() = retryFirstThenContinue(RestoringDataMode.Offline)

    @Test
    fun aFailedRunOffersRetryFirstAndContinueSecond() = retryFirstThenContinue(RestoringDataMode.Failed)

    @Test
    fun duringARetryTheDockStaysAndOnlyContinueCanBePressed() {
        show(RestoringDataMode.Retrying)

        // The busy retry button ignores clicks; the way on stays open.
        compose.onNodeWithTag(RestoringDataTags.RETRY).performClick()
        compose.onNodeWithTag(RestoringDataTags.CONTINUE).performClick()

        assertEquals(0, retries)
        assertEquals(1, continues)
    }

    @Test
    fun theModeFollowsTheRoutingStateAndConnectivity() {
        val waiting = AppDestination.RestoringData(canContinue = false, failed = false)
        val slow = AppDestination.RestoringData(canContinue = true, failed = false)
        val failed = AppDestination.RestoringData(canContinue = true, failed = true)

        assertEquals(RestoringDataMode.Loading, waiting.toMode(online = true))
        assertEquals(RestoringDataMode.Slow, slow.toMode(online = true))
        assertEquals(RestoringDataMode.Failed, failed.toMode(online = true))
        assertEquals(RestoringDataMode.Offline, failed.toMode(online = false))
        assertEquals(RestoringDataMode.Retrying, failed.copy(retrying = true).toMode(online = false))
    }
}

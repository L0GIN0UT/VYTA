package app.vyta.ui.onboarding

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.goals.ActivityLevel
import app.vyta.testing.TestApp
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Onboarding on the real activity: a signed-in user without a plan lands on the first step. */
@RunWith(RobolectricTestRunner::class)
class OnboardingJourneysTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
    }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun launchSignedInWithoutPlan() {
        TestApp.storeSession()
        TestApp.boot()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        waitForText(R.string.about_title)
    }

    private fun waitForText(
        @StringRes id: Int,
    ) = compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForTag(tag: String) =
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun click(tag: String) {
        waitForTag(tag)
        val node = compose.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    @Test
    fun theSexIsNotPreselectedAndContinuingNeedsIt() {
        launchSignedInWithoutPlan()

        compose.onNodeWithTag(OnboardingTags.ABOUT_NEXT).assertIsNotEnabled()
        click(OnboardingTags.SEX_FEMALE)
        compose.onNodeWithTag(OnboardingTags.ABOUT_NEXT).assertIsEnabled()
    }

    @Test
    fun anAgeUnder18ShowsTheAdultsOnlyScreenAndTheWayBack() {
        launchSignedInWithoutPlan()
        click(OnboardingTags.SEX_MALE)
        val decrement = text(R.string.age_decrement)
        // 30 -> 17.
        repeat(AGE_STEPS_DOWN) {
            compose.onAllNodesWithContentDescription(decrement)[0].performScrollTo().performClick()
        }

        click(OnboardingTags.ABOUT_NEXT)

        waitForText(R.string.under18_title)
        compose.onAllNodesWithText(text(R.string.activity_title)).assertCountEquals(0)
        click(OnboardingTags.UNDER18_CHANGE_AGE)
        waitForText(R.string.about_title)
    }

    @Test
    fun theStepsWalkForwardAndBackWithTheTopBarArrow() {
        launchSignedInWithoutPlan()
        click(OnboardingTags.SEX_MALE)
        click(OnboardingTags.ABOUT_NEXT)
        waitForText(R.string.activity_title)
        click(OnboardingTags.activity(ActivityLevel.MODERATE))
        click(OnboardingTags.ACTIVITY_NEXT)
        waitForText(R.string.goal_title)

        compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        waitForText(R.string.activity_title)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
        const val AGE_STEPS_DOWN = 13
    }
}

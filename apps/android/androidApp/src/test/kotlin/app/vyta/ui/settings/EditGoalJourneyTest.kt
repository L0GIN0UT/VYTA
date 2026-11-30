package app.vyta.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.testing.TestApp
import app.vyta.ui.profile.ProfileTags
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/**
 * The journey the owner cares about: profile, "Изменить" on the goal card, pick a pace, save. It runs on the real
 * activity and object graph (in-memory database, fake platform services) and checks the stored plan at the end.
 */
@RunWith(RobolectricTestRunner::class)
class EditGoalJourneyTest {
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

    private fun waitForTag(tag: String) {
        compose.waitUntil { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    @Test
    fun profileEditGoalPickAPaceSaveStoresTheNewPlanAndReturnsToTheProfile() {
        TestApp.storeSession()
        TestApp.savePlan()
        TestApp.boot()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil { compose.onAllNodesWithText(text(R.string.nav_profile)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.nav_profile)).performClick()
        waitForTag(ProfileTags.EDIT_GOAL)

        compose.onNodeWithTag(ProfileTags.EDIT_GOAL).performScrollTo().performClick()
        waitForTag(EditGoalTags.SCREEN)
        compose.onNodeWithTag(EditGoalTags.goal(GoalChoice.CUT)).performClick()
        val pace = SOFT_PACE
        waitForTag(EditGoalTags.pace(pace))
        compose.onNodeWithTag(EditGoalTags.pace(pace)).performClick()
        compose.onNodeWithTag(EditGoalTags.pace(pace)).assertIsSelected()
        compose.onNodeWithTag(EditGoalTags.SAVE).assertIsEnabled().performClick()

        waitForTag(ProfileTags.SCREEN)
        val saved = runBlocking { TestApp.get<ProfileRepository>().plans().last() }
        assertEquals(GoalType.CUT, saved.goalType)
        assertEquals(-pace, saved.rateKgPerWeek)
    }

    private companion object {
        // The softest cut pace: offered at every body weight, and not the default one.
        const val SOFT_PACE = 0.25
    }
}

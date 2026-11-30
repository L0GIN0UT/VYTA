package app.vyta.ui.auth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.goals.ObserveHasPlan
import app.vyta.testing.FakeAuthApi
import app.vyta.testing.TestApp
import app.vyta.ui.onboarding.OnboardingTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * Whole journeys through the real activity, navigation and object graph; only the server is scripted.
 * Nodes are found by test tag or by resource text, never by literal Russian copy.
 */
@RunWith(RobolectricTestRunner::class)
class AuthJourneysTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val api = FakeAuthApi()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
    }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun launch() {
        api.install()
        TestApp.boot()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    private fun waitForText(
        @StringRes id: Int,
    ) = compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForTag(tag: String) = compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithTagCount(tag) > 0 }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun click(tag: String) {
        waitForTag(tag)
        val node = compose.onNodeWithTag(tag)
        // Docked buttons are not inside a scroll container; content buttons are.
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    private fun field(tag: String): SemanticsNodeInteraction =
        compose.onNode(hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))))

    private fun type(tag: String, value: String) {
        waitForTag(tag)
        field(tag).performTextInput(value)
        compose.waitForIdle()
    }

    private fun registerThroughTheCodeStep() {
        click(AuthTags.WELCOME_INVITE)
        type(AuthTags.FLOW_INVITE, "abcdefghjkmn")
        type(AuthTags.FLOW_EMAIL, "demo@example.com")
        click(AuthTags.FLOW_SEND_CODE)
        type(AuthTags.FLOW_CODE, FakeAuthApi.CODE)
    }

    @Test
    fun registeringWithACodeLeadsThroughOnboardingAndThePlanToTheDiary() {
        launch()

        registerThroughTheCodeStep()
        type(AuthTags.FLOW_PASSWORD, "correct horse battery")
        type(AuthTags.FLOW_REPEAT, "correct horse battery")
        click(AuthTags.FLOW_SUBMIT_PASSWORD)

        // The session arrived; a new account has nothing on the server, so its first pull ends empty and the
        // root graph switches to onboarding by itself.
        TestApp.completeInitialPull()
        waitForText(R.string.about_title)
        click(OnboardingTags.SEX_MALE)
        click(OnboardingTags.ABOUT_NEXT)
        click(OnboardingTags.ACTIVITY_NEXT)
        click(OnboardingTags.GOAL_CALCULATE)
        waitForTag(OnboardingTags.PLAN_KCAL)
        click(OnboardingTags.PLAN_START)

        waitForText(R.string.nav_diary)
        compose.onAllNodesWithText(text(R.string.about_title)).assertCountEquals(0)
        assertTrue(runBlocking { TestApp.get<ObserveHasPlan>()().first() })
    }

    @Test
    fun aWrongCodeShowsTheAttemptsLeftAndAllowsTypingAgain() {
        launch()
        click(AuthTags.WELCOME_INVITE)
        type(AuthTags.FLOW_INVITE, "abcdefghjkmn")
        type(AuthTags.FLOW_EMAIL, "demo@example.com")
        click(AuthTags.FLOW_SEND_CODE)

        type(AuthTags.FLOW_CODE, "111111")

        // Four attempts are left after the first wrong code (the count comes from the plural resource).
        val expected =
            ApplicationProvider.getApplicationContext<Context>().resources.getQuantityString(
                R.plurals.code_attempts_left,
                4,
                4,
            )
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty() }
        type(AuthTags.FLOW_CODE, "2")
        compose.onAllNodesWithText(expected).assertCountEquals(0)
    }

    @Test
    fun aRateLimitedLoginClosesTheButtonAndShowsTheCountdown() {
        api.loginResult = AuthResult.Failure(AuthError.RateLimited(LOCK_SECONDS))
        launch()
        click(AuthTags.WELCOME_LOGIN)
        type(AuthTags.LOGIN_EMAIL, "demo@example.com")
        type(AuthTags.LOGIN_PASSWORD, "whatever-password")
        compose.onNodeWithTag(AuthTags.LOGIN_SUBMIT).assertIsEnabled()

        click(AuthTags.LOGIN_SUBMIT)

        waitForText(R.string.login_limited_title)
        compose.onNodeWithTag(AuthTags.LOGIN_SUBMIT).assertIsNotEnabled()
    }

    @Test
    fun aNetworkFailureOnLoginKeepsTheFieldsAndOffersARetry() {
        api.loginResult = AuthResult.Failure(AuthError.Network)
        launch()
        click(AuthTags.WELCOME_LOGIN)
        type(AuthTags.LOGIN_EMAIL, "demo@example.com")
        type(AuthTags.LOGIN_PASSWORD, "whatever-password")

        click(AuthTags.LOGIN_SUBMIT)

        waitForText(R.string.auth_network_title)
        compose.onAllNodesWithText(text(R.string.auth_retry)).assertCountEquals(1)
        compose.onAllNodesWithText("demo@example.com").assertCountEquals(1)
    }

    @Test
    fun forgottenPasswordGoesThroughCodeAndNewPasswordBackToAPrefilledLogin() {
        launch()
        click(AuthTags.WELCOME_LOGIN)
        click(AuthTags.LOGIN_FORGOT)
        type(AuthTags.FLOW_EMAIL, "demo@example.com")
        click(AuthTags.FLOW_SEND_CODE)
        type(AuthTags.FLOW_CODE, FakeAuthApi.CODE)
        type(AuthTags.FLOW_PASSWORD, "brand new password")
        type(AuthTags.FLOW_REPEAT, "brand new password")
        click(AuthTags.FLOW_SUBMIT_PASSWORD)

        waitForText(R.string.done_title)
        click(AuthTags.FLOW_DONE_LOGIN)

        waitForText(R.string.login_title)
        compose.onAllNodesWithText("demo@example.com").assertCountEquals(1)
    }

    @Test
    fun leavingThePasswordStepAsksForConfirmation() {
        launch()
        registerThroughTheCodeStep()
        waitForTag(AuthTags.FLOW_PASSWORD)

        compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        compose.waitForIdle()

        compose.onNode(isDialog()).assertExists()
        waitForText(R.string.leave_confirm)
        compose.onNodeWithText(text(R.string.leave_confirm)).performClick()
        compose.waitForIdle()

        // Confirming leaves the flow: back to the welcome screen.
        waitForText(R.string.welcome_title)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
        const val LOCK_SECONDS = 900L
    }
}

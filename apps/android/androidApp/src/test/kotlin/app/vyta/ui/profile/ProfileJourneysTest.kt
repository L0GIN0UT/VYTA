package app.vyta.ui.profile

import android.content.Context
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.account.AccountPasswordApi
import app.vyta.shared.account.KtorAccountPasswordApi
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.createHttpClient
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.ThemeMode
import app.vyta.testing.FakeNetworkMonitor
import app.vyta.testing.TestApp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Profile journeys on the real activity and object graph (in-memory database, fake platform services): a signed-in
 * user with a plan opens the profile tab and uses it.
 */
@RunWith(RobolectricTestRunner::class)
class ProfileJourneysTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val day = LocalDate(2026, 3, 10)
    private val sessionBody =
        """{"access_token":"new-access","refresh_token":"new-refresh","token_type":"bearer","expires_in":900,
           "user":{"id":"user-1","email":"demo@example.com","role":"user"}}"""

    @After
    fun close() {
        scenario?.close()
    }

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    private fun openProfile() {
        TestApp.storeSession()
        TestApp.savePlan()
        TestApp.boot()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        compose.waitUntil { compose.onAllNodesWithText(text(R.string.nav_profile)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.nav_profile)).performClick()
        compose.waitUntil { compose.onAllNodesWithTag(ProfileTags.SCREEN).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForText(value: String) {
        compose.waitUntil { compose.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        // A step change animates; wait until only the new step is left.
        compose.waitForIdle()
    }

    private fun unsyncedOp(): String {
        runBlocking { TestApp.get<DiaryRepository>().addWater(day, 250) }
        return TestApp
            .get<VytaDatabase>()
            .outboxQueries
            .selectAll(MAX_OPS)
            .executeAsList()
            .first()
            .op_id
    }

    private fun answerPasswordEndpoints(
        startStatus: HttpStatusCode = HttpStatusCode.Accepted,
        completeStatus: HttpStatusCode = HttpStatusCode.OK,
    ) {
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        val client =
            createHttpClient(
                MockEngine { request ->
                    when {
                        request.url.encodedPath.endsWith("/complete") ||
                            request.url.encodedPath.endsWith("/complete-forgot") -> {
                            respond(
                                if (completeStatus ==
                                    HttpStatusCode.OK
                                ) {
                                    sessionBody
                                } else {
                                    "{}"
                                },
                                completeStatus,
                                json,
                            )
                        }

                        else -> {
                            respond("{}", startStatus, json)
                        }
                    }
                },
            )
        loadKoinModules(
            module { single<AccountPasswordApi> { KtorAccountPasswordApi(client, ApiConfig("https://api.test")) } },
        )
    }

    @Test
    fun theThemeSwitchIsStoredAndMarkedSelected() {
        openProfile()

        compose.onNodeWithTag(ProfileTags.theme(ThemeMode.DARK)).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(ProfileTags.theme(ThemeMode.DARK)).assertIsSelected()
        assertEquals(
            ThemeMode.DARK,
            runBlocking {
                TestApp
                    .get<SettingsStore>()
                    .settings
                    .first()
                    .themeMode
            },
        )
    }

    @Test
    fun retryPutsTheRefusedChangesBackAndTheCardShowsThemAsWaiting() {
        val op = unsyncedOp()
        TestApp.get<VytaDatabase>().outboxQueries.markDeadWithError("server_422", op)
        openProfile()
        waitForText(plural(R.plurals.sync_card_failed_title, 1))

        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).performScrollTo().performClick()

        waitForText(plural(R.plurals.sync_row_pending, 1))
        assertEquals(
            0L,
            TestApp
                .get<VytaDatabase>()
                .outboxQueries
                .countDead()
                .executeAsOne(),
        )
    }

    @Test
    fun theProfileScreenItselfIsNotSecure() {
        openProfile()

        assertScreenIsSecure(false)
    }

    @Test
    fun withNoNetworkTheCardOffersNoActions() {
        unsyncedOp()
        openProfile()
        TestApp.get<app.vyta.shared.sync.NetworkMonitor>().let { (it as FakeNetworkMonitor).isOnline.value = false }

        waitForText(plural(R.plurals.sync_row_offline, 1))
        compose.onAllNodesWithTag(ProfileTags.SYNC_PRIMARY).assertCountEquals(0)
    }

    @Test
    fun signingOutWithEverythingSentLeavesTheAppAndBackDoesNotComeBack() {
        openProfile()

        compose.onNodeWithTag(ProfileTags.SIGN_OUT).performScrollTo().performClick()
        waitForText(text(R.string.signout_body_clean))
        compose.onAllNodesWithText(text(R.string.signout_confirm)).onLast().performClick()
        compose.waitUntil { compose.onAllNodesWithTag(ProfileTags.SCREEN).fetchSemanticsNodes().isEmpty() }

        assertEquals(SessionState.SignedOut, TestApp.get<AuthRepository>().currentUser.value)
        scenario?.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onAllNodesWithTag(ProfileTags.SCREEN).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.nav_profile)).assertCountEquals(0)
    }

    @Test
    fun signingOutWithUnsentChangesWarnsFirstAndLeavingWithoutSendingSignsOut() {
        unsyncedOp()
        openProfile()

        compose.onNodeWithTag(ProfileTags.SIGN_OUT).performScrollTo().performClick()
        waitForText(text(R.string.signout_without_sending))
        assertTrue(TestApp.get<AuthRepository>().currentUser.value is SessionState.SignedIn, "still signed in")

        compose.onNodeWithText(text(R.string.signout_without_sending)).performClick()
        compose.waitUntil { compose.onAllNodesWithTag(ProfileTags.SCREEN).fetchSemanticsNodes().isEmpty() }

        assertEquals(SessionState.SignedOut, TestApp.get<AuthRepository>().currentUser.value)
    }

    @Test
    fun cancellingTheSignOutWarningKeepsTheUserSignedIn() {
        unsyncedOp()
        openProfile()

        compose.onNodeWithTag(ProfileTags.SIGN_OUT).performScrollTo().performClick()
        waitForText(text(R.string.signout_without_sending))
        compose.onNodeWithText(text(R.string.signout_stay)).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText(text(R.string.signout_without_sending)).assertCountEquals(0)
        assertTrue(TestApp.get<AuthRepository>().currentUser.value is SessionState.SignedIn)
    }

    private fun plural(id: Int, count: Int) =
        ApplicationProvider.getApplicationContext<Context>().resources.getQuantityString(id, count, count)

    private fun fillPasswordForm() {
        compose.onNodeWithContentDescription(text(R.string.password_current_label)).performTextInput("Pelikan2026")
        compose.onNodeWithContentDescription(text(R.string.password_new_label)).performTextInput("Kestrel-2027-lake")
        compose.onNodeWithContentDescription(text(R.string.password_repeat_label)).performTextInput("Kestrel-2027-lake")
    }

    @Test
    fun changingThePasswordWithTheEmailedCodeEndsOnTheProfileWithASnackbar() {
        answerPasswordEndpoints()
        openProfile()

        compose.onNodeWithTag(ProfileTags.CHANGE_PASSWORD).performScrollTo().performClick()
        waitForTag(PasswordTags.CTA)
        assertScreenIsSecure(true)
        fillPasswordForm()
        compose.onNodeWithTag(PasswordTags.CTA).performClick()
        waitForTag(PasswordTags.CODE_INPUT)
        compose.onNodeWithTag(PasswordTags.CODE_INPUT).performTextInput("482915")

        waitForTag(ProfileTags.SCREEN)
        waitForText(text(R.string.message_password_changed))
        assertScreenIsSecure(false)
    }

    private fun assertScreenIsSecure(secure: Boolean) {
        var flags = 0
        scenario?.onActivity { flags = it.window.attributes.flags }
        assertEquals(secure, flags and WindowManager.LayoutParams.FLAG_SECURE != 0, "FLAG_SECURE")
    }

    @Test
    fun theForgotCurrentPasswordFlowGoesThroughCodeAndNewPassword() {
        answerPasswordEndpoints()
        openProfile()

        compose.onNodeWithTag(ProfileTags.CHANGE_PASSWORD).performScrollTo().performClick()
        waitForTag(PasswordTags.FORGOT_LINK)
        compose.onNodeWithTag(PasswordTags.FORGOT_LINK).performClick()
        waitForTag(PasswordTags.CODE_INPUT)
        compose.onNodeWithTag(PasswordTags.CODE_INPUT).performTextInput("482915")
        waitForText(text(R.string.password_forgot_title))
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.password_new_label)).performTextInput("Kestrel-2027-lake")
        compose
            .onNodeWithContentDescription(
                text(R.string.password_repeat_label_short),
            ).performTextInput("Kestrel-2027-lake")
        compose.onNodeWithTag(PasswordTags.CTA).performClick()

        waitForTag(ProfileTags.SCREEN)
        waitForText(text(R.string.message_password_changed))
    }

    @Test
    fun aWrongCurrentPasswordIsExplainedAndStaysOnTheForm() {
        val json = headersOf(HttpHeaders.ContentType, "application/problem+json")
        val client =
            createHttpClient(
                MockEngine { respond("""{"status":403,"code":"invalid_password"}""", HttpStatusCode.Forbidden, json) },
            )
        loadKoinModules(
            module { single<AccountPasswordApi> { KtorAccountPasswordApi(client, ApiConfig("https://api.test")) } },
        )
        openProfile()

        compose.onNodeWithTag(ProfileTags.CHANGE_PASSWORD).performScrollTo().performClick()
        waitForTag(PasswordTags.CTA)
        fillPasswordForm()
        compose.onNodeWithTag(PasswordTags.CTA).performClick()

        waitForText(text(R.string.password_current_wrong))
        compose.onAllNodesWithTag(PasswordTags.CODE_INPUT).assertCountEquals(0)
    }

    private companion object {
        const val MAX_OPS = 100L
    }
}

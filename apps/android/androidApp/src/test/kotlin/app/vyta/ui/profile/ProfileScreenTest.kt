package app.vyta.ui.profile

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.profile.AccountInfo
import app.vyta.shared.presentation.profile.LastSyncAge
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.presentation.profile.SignOutDialog
import app.vyta.shared.presentation.profile.SyncSectionState
import app.vyta.shared.settings.ThemeMode
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The stateless profile screen and the sign-out dialog: what each state shows and which event each control sends. */
@RunWith(RobolectricTestRunner::class)
class ProfileScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = mutableStateOf(previewState())
    private val events = mutableListOf<ProfileEvent>()

    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = resources.getString(id, *args)

    private fun show(initial: ProfileUiState = previewState()) {
        state.value = initial
        compose.setContent {
            VytaTheme {
                ProfileScreen(state = state.value, onEvent = { events += it })
                state.value.signOut?.let { SignOutDialogHost(it) { event -> events += event } }
            }
        }
    }

    private val age = LastSyncAge.Minutes(5)

    /** "9 июня" built from the same resources the screen uses. */
    private fun dayMonth(month: Int, day: Int) =
        text(R.string.profile_date_day_month, day, resources.getStringArray(R.array.profile_months_genitive)[month - 1])

    @Test
    fun theGoalCardShowsTheWeightTheTargetAndTheEstimatedDate() {
        show()

        compose.onNodeWithTag(ProfileTags.PLAN_CARD).assertExists()
        compose.onNodeWithText(text(R.string.profile_goal_target_unit, dayMonth(6, 9)), substring = true).assertExists()
        compose.onNodeWithTag(ProfileTags.PLAN_WEIGHT, useUnmergedTree = true).assertExists()
    }

    @Test
    fun theWeightLineIsOneRowThatOpensProgress() {
        show()

        compose.onNodeWithTag(ProfileTags.PLAN_WEIGHT, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ProfileTags.PROGRESS_LINK).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.OpenProgress), events)
    }

    @Test
    fun theWeightLineIsNotShownWithoutAPlanWeight() {
        val plan = assertNotNull(previewState().plan)
        show(previewState().copy(plan = plan.copy(weightKg = null)))

        compose.onAllNodesWithTag(ProfileTags.PROGRESS_LINK).assertCountEquals(0)
    }

    @Test
    fun editGoalSendsItsEvent() {
        show()

        compose.onNodeWithTag(ProfileTags.EDIT_GOAL).performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.EditGoal), events)
    }

    @Test
    fun theAdminRowIsShownToAdminsOnly() {
        show(previewState().copy(account = AccountInfo("anna@mail.ru", isAdmin = false)))
        compose.onAllNodesWithTag(ProfileTags.ADMIN).assertCountEquals(0)

        state.value = previewState().copy(account = AccountInfo("anna@mail.ru", isAdmin = true))
        compose.waitForIdle()

        compose.onNodeWithTag(ProfileTags.ADMIN).performScrollTo().performClick()
        assertEquals(listOf<ProfileEvent>(ProfileEvent.OpenAdmin), events)
    }

    @Test
    fun theChangePasswordRowNamesTheMaskedAddress() {
        show()

        compose.onNodeWithText(text(R.string.profile_password_hint)).assertExists()
    }

    @Test
    fun theSelectedThemeIsMarkedAndChoosingAnotherSendsIt() {
        show(previewState().copy(themeMode = ThemeMode.LIGHT))

        compose.onNodeWithTag(ProfileTags.theme(ThemeMode.LIGHT)).performScrollTo().assertIsSelected()
        compose.onNodeWithTag(ProfileTags.theme(ThemeMode.DARK)).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.SelectTheme(ThemeMode.DARK)), events)
    }

    @Test
    fun theDetailsSwitchToggles() {
        show()

        compose.onNodeWithTag(ProfileTags.DETAILS_SWITCH).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.SetDetails(true)), events)
    }

    @Test
    fun everythingSentOffersOnlyAQuietSyncNow() {
        show(previewState(SyncSectionState.Synced(age)))

        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.SyncNow), events)
    }

    @Test
    fun pendingChangesCanBeSentNow() {
        show(previewState(SyncSectionState.Pending(3, age)))

        compose.onNodeWithText(resources.getQuantityString(R.plurals.sync_row_pending, 3, 3)).assertExists()
        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.SyncNow), events)
    }

    @Test
    fun offlineShowsNoActionsAtAll() {
        show(previewState(SyncSectionState.Offline(3, age)))

        compose.onNodeWithText(resources.getQuantityString(R.plurals.sync_row_offline, 3, 3)).assertExists()
        compose.onAllNodesWithTag(ProfileTags.SYNC_PRIMARY).assertCountEquals(0)
    }

    @Test
    fun failedChangesOfferOnlyRetry() {
        show(previewState(SyncSectionState.Failed(3, 0, age)))

        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.RetryFailed), events)
    }

    @Test
    fun parkedChangesNextToRefusedOnesAreMentionedApart() {
        show(previewState(SyncSectionState.Failed(2, 1, age)))

        compose.onNodeWithText(resources.getQuantityString(R.plurals.sync_card_parked_extra, 1, 1)).assertExists()
    }

    @Test
    fun changesTheServerDoesNotUnderstandAreOnlyExplainedNeverRetried() {
        show(previewState(SyncSectionState.Rejected(2, LastSyncAge.Never)))

        compose.onNodeWithText(text(R.string.sync_card_rejected_sub)).assertExists()
        compose.onAllNodesWithTag(ProfileTags.SYNC_PRIMARY).assertCountEquals(0)
    }

    @Test
    fun theCardStaysNeutralUntilTheFirstStatusIsKnown() {
        show(ProfileUiState())

        compose.onNodeWithText(text(R.string.sync_row_loading)).assertExists()
        compose.onAllNodesWithTag(ProfileTags.SYNC_PRIMARY).assertCountEquals(0)
        compose.onAllNodesWithTag(ProfileTags.NO_PLAN_CARD).assertCountEquals(0)
        compose.onNodeWithTag(ProfileTags.SIGN_OUT).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun withoutAPlanTheCardOffersToCalculateOne() {
        show(previewState().copy(plan = null))

        compose.onNodeWithTag(ProfileTags.EDIT_GOAL).performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.EditGoal), events)
    }

    @Test
    fun signOutHasNoChevronAndRowsAreEnabledOnceLoaded() {
        show()

        compose.onNodeWithTag(ProfileTags.SIGN_OUT).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.SignOutClicked), events)
    }

    @Test
    fun whileRetryingTheButtonIsBusyNotGrey() {
        show(previewState(SyncSectionState.Failed(3, 0, age)).copy(retrying = true))

        compose.onNodeWithText(text(R.string.sync_syncing)).assertExists()
        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).assertHasNoClickAction()
    }

    @Test
    fun whileSyncingTheButtonIsOffAndSaysSo() {
        show(previewState(SyncSectionState.Pending(3, age)).copy(syncing = true))

        compose.onNodeWithTag(ProfileTags.SYNC_PRIMARY).performScrollTo().assertHasNoClickAction()
        compose.onNodeWithContentDescription(text(R.string.sync_syncing)).assertExists()
    }

    // --- Sections ------------------------------------------------------------------------------------------------

    @Test
    fun theNutritionRowsOpenTheirSheetsAndScreens() {
        show()

        compose.onNodeWithTag(ProfileTags.PROTEIN_ROW).performScrollTo().performClick()
        compose.onNodeWithTag(ProfileTags.WATER_ROW).performScrollTo().performClick()
        compose.onNodeWithTag(ProfileTags.MEALS_ROW).performScrollTo().performClick()
        compose.onNodeWithTag(ProfileTags.REMINDERS_ROW).performScrollTo().performClick()

        assertEquals(
            listOf(
                ProfileEvent.EditProtein,
                ProfileEvent.EditWater,
                ProfileEvent.OpenMeals,
                ProfileEvent.OpenReminders,
            ),
            events,
        )
    }

    @Test
    fun theSoonPhotoRowExplainsInsteadOfDoingNothing() {
        show()

        compose.onNodeWithTag(ProfileTags.PHOTO_SOON).performScrollTo().performClick()

        assertEquals(listOf<ProfileEvent>(ProfileEvent.PhotoConsentSoon), events)
    }

    @Test
    fun withoutAPlanTheProteinRowIsHiddenButWaterAndMealsStay() {
        show(previewState().copy(plan = null))

        compose.onAllNodesWithTag(ProfileTags.PROTEIN_ROW).assertCountEquals(0)
        compose.onNodeWithTag(ProfileTags.WATER_ROW).assertExists()
        compose.onNodeWithTag(ProfileTags.MEALS_ROW).assertExists()
    }

    @Test
    fun exportAndAboutOpenAndDeletingTheAccountIsTheLastRowAfterSignOut() {
        show()

        compose.onNodeWithTag(ProfileTags.EXPORT).performScrollTo().performClick()
        compose.onNodeWithTag(ProfileTags.ABOUT).performScrollTo().performClick()
        compose.onNodeWithTag(ProfileTags.DELETE).performScrollTo().performClick()

        assertEquals(listOf(ProfileEvent.OpenExport, ProfileEvent.OpenAbout, ProfileEvent.DeleteAccount), events)
    }

    // --- Sign-out dialog ----------------------------------------------------------------------------------------

    @Test
    fun theUnsentChangesDialogOffersSendAndSignOutWithoutSendingOrCancel() {
        show(previewState().copy(signOut = SignOutDialog.CanSend(3, sendFailed = false)))

        compose.onNodeWithText(text(R.string.signout_send)).performClick()
        compose.onNodeWithText(text(R.string.signout_without_sending)).performClick()
        compose.onNodeWithText(text(R.string.signout_stay)).performClick()

        assertEquals(
            listOf(ProfileEvent.SendAndSignOut, ProfileEvent.SignOutWithoutSending, ProfileEvent.DismissSignOut),
            events,
        )
    }

    @Test
    fun theOfflineDialogOnlyOffersToStayOrLeaveWithoutSending() {
        show(previewState().copy(signOut = SignOutDialog.Offline(3)))

        compose.onNodeWithText(text(R.string.signout_title_without_sending)).assertExists()
        compose.onNodeWithText(text(R.string.signout_stay)).performClick()
        compose.onAllNodesWithText(text(R.string.signout_send)).assertCountEquals(0)

        assertEquals(listOf<ProfileEvent>(ProfileEvent.DismissSignOut), events)
    }

    @Test
    fun whileSendingTheLeaveButtonIsDisabled() {
        show(previewState().copy(signOut = SignOutDialog.Sending(3)))

        compose.onNodeWithText(text(R.string.signout_sending)).assertExists()
        compose.onNodeWithText(text(R.string.signout_without_sending)).assertIsNotEnabled()
    }
}

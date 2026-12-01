@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.goals.GoalType
import app.vyta.shared.presentation.onboarding.PaceTag
import app.vyta.shared.presentation.profile.AccountInfo
import app.vyta.shared.presentation.profile.LastSyncAge
import app.vyta.shared.presentation.profile.PlanSummary
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.presentation.profile.ReminderSummary
import app.vyta.shared.presentation.profile.SyncSectionState
import app.vyta.shared.settings.ThemeMode
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.preview.VytaTallPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

private val TitleMinHeight = 64.dp

/** The profile tab: account, goal, nutrition, reminders and the data/account actions. Stateless. */
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onEvent: (ProfileEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).verticalScroll(rememberScrollState())
                .padding(bottom = VytaSpacing.L)
                .testTag(ProfileTags.SCREEN),
    ) {
        Text(
            text = stringResource(R.string.profile_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VytaTheme.colors.ink,
            modifier =
                Modifier
                    .heightIn(min = TitleMinHeight)
                    .padding(start = VytaSpacing.Xl, end = VytaSpacing.L, top = VytaSpacing.L)
                    .semantics { heading() },
        )
        AccountHeader(state.account?.email)
        GoalSection(state, onEvent)
        NutritionSection(state, onEvent)
        NotificationsSection(state, onEvent)
        DataSection(state, onEvent)
    }
}

/** Test handles of the profile screen; node lookup by tag keeps tests independent of the Russian copy. */
object ProfileTags {
    const val SCREEN = "profile_screen"
    const val PLAN_CARD = "profile_plan_card"
    const val NO_PLAN_CARD = "profile_no_plan_card"
    const val EDIT_GOAL = "profile_edit_goal"
    const val ACCOUNT_HEADER = "profile_account_header"
    const val NUTRITION_CARD = "profile_nutrition_card"
    const val PROTEIN_ROW = "profile_protein_row"
    const val WATER_ROW = "profile_water_row"
    const val MEALS_ROW = "profile_meals_row"
    const val REMINDERS_ROW = "profile_reminders_row"
    const val PROGRESS_LINK = "profile_progress_link"
    const val PLAN_WEIGHT = "profile_plan_weight"
    const val PHOTO_SOON = "profile_photo_soon"
    const val EXPORT = "profile_export"
    const val ABOUT = "profile_about"
    const val DELETE = "profile_delete"
    const val DETAILS_SWITCH = "profile_details_switch"
    const val SYNC_CARD = "profile_sync_card"
    const val SYNC_PRIMARY = "profile_sync_primary"
    const val CHANGE_PASSWORD = "profile_change_password"
    const val SIGN_OUT = "profile_sign_out"
    const val ADMIN = "profile_admin"

    fun theme(mode: ThemeMode) = "profile_theme_${mode.name.lowercase()}"
}

// --- Previews -----------------------------------------------------------------------------------------------------

private val PreviewToday = LocalDate(2026, 3, 10)

@Suppress("MagicNumber") // sample data of the previews
internal fun previewPlan(withTarget: Boolean = true) =
    PlanSummary(
        goalType = GoalType.CUT,
        rateKgPerWeek = -0.5,
        kcalTarget = 2150,
        proteinG = 141,
        fatG = 63,
        carbG = 255,
        weightKg = 78.4,
        targetWeightKg = if (withTarget) 72.0 else null,
        expectedGoalDate = if (withTarget) LocalDate(2026, 6, 9) else null,
        today = PreviewToday,
        weightRecordedOn = LocalDate(2026, 3, 9),
        paceTag = PaceTag.USUAL,
    )

@Suppress("MagicNumber") // sample data of the previews
internal fun previewState(sync: SyncSectionState = SyncSectionState.Synced(LastSyncAge.Minutes(5))) =
    ProfileUiState(
        loaded = true,
        account = AccountInfo("anna@mail.ru", isAdmin = true),
        plan = previewPlan(),
        sync = sync,
        waterGoalMl = 2000,
        mealNames = listOf("Завтрак", "Обед", "Ужин", "Перекус"),
        reminders = ReminderSummary(4, 5),
    )

@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun ProfilePreview() {
    VytaTheme { ProfileScreen(previewState(), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun ProfileMaintainNonAdminPreview() {
    VytaTheme {
        ProfileScreen(
            previewState().copy(
                account = AccountInfo("anna@mail.ru", isAdmin = false),
                plan = previewPlan(withTarget = false).copy(goalType = GoalType.MAINTAIN, rateKgPerWeek = 0.0),
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ProfileNoPlanPreview() {
    VytaTheme { ProfileScreen(previewState().copy(plan = null), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ProfileLoadingPreview() {
    VytaTheme { ProfileScreen(ProfileUiState(), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ProfileSyncingPreview() {
    VytaTheme {
        ProfileScreen(
            previewState(SyncSectionState.Pending(3, LastSyncAge.Minutes(5))).copy(syncing = true),
            onEvent = {},
        )
    }
}

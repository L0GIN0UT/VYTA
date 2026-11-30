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
import app.vyta.shared.presentation.profile.AccountInfo
import app.vyta.shared.presentation.profile.LastSyncAge
import app.vyta.shared.presentation.profile.PlanSummary
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.presentation.profile.SyncSectionState
import app.vyta.shared.settings.ThemeMode
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

private val RowMinHeight = 64.dp

/** The profile tab: goal, sync status, settings and the account. Stateless; [ProfileDestinations] hoists the state. */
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
                    .heightIn(min = RowMinHeight)
                    .padding(start = VytaSpacing.Xl, end = VytaSpacing.L, top = VytaSpacing.L)
                    .semantics { heading() },
        )
        if (state.loaded) {
            val plan = state.plan
            if (plan != null) {
                PlanCard(plan, onEdit = { onEvent(ProfileEvent.EditGoal) })
            } else {
                NoPlanCard(onCalculate = { onEvent(ProfileEvent.EditGoal) })
            }
        }
        SectionTitle(stringResource(R.string.profile_section_sync))
        SyncCard(state, onEvent)
        SectionTitle(stringResource(R.string.profile_section_settings))
        SettingsCard(state, onEvent)
        SectionTitle(stringResource(R.string.profile_section_account))
        AccountCard(state.account, enabled = state.loaded, onEvent = onEvent)
        AboutCard()
    }
}

/** Credit that the licence of Open Food Facts data (ODbL) requires. */
@Composable
private fun AboutCard() {
    ProfileCard {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowMinHeight)
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                    .testTag(ProfileTags.ABOUT_ODBL),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.profile_about_title),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
            Text(
                text = stringResource(R.string.profile_about_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
            Text(
                text = stringResource(R.string.source_off_attribution),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = VytaTheme.colors.sec,
        modifier =
            Modifier
                .padding(start = VytaSpacing.Xxl, end = VytaSpacing.Xxl, top = VytaSpacing.L, bottom = VytaSpacing.S)
                .semantics { heading() },
    )
}

@Composable
internal fun ProfileCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier =
            modifier
                .padding(horizontal = VytaSpacing.Screen)
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(VytaTheme.colors.surf),
    ) { content() }
}

/** Test handles of the profile screen; node lookup by tag keeps tests independent of the Russian copy. */
object ProfileTags {
    const val SCREEN = "profile_screen"
    const val ABOUT_ODBL = "profile_about_odbl"
    const val PLAN_CARD = "profile_plan_card"
    const val NO_PLAN_CARD = "profile_no_plan_card"
    const val EDIT_GOAL = "profile_edit_goal"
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
    )

@Suppress("MagicNumber") // sample data of the previews
internal fun previewState(sync: SyncSectionState = SyncSectionState.Synced(LastSyncAge.Minutes(5))) =
    ProfileUiState(
        loaded = true,
        account = AccountInfo("anna@mail.ru", isAdmin = true),
        plan = previewPlan(),
        sync = sync,
    )

@VytaPreviews
@Composable
private fun ProfilePreview() {
    VytaTheme { ProfileScreen(previewState(), onEvent = {}) }
}

@VytaPreviews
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
@Composable
private fun ProfileNoPlanPreview() {
    VytaTheme { ProfileScreen(previewState().copy(plan = null), onEvent = {}) }
}

@VytaPreviews
@Composable
private fun ProfileLoadingPreview() {
    VytaTheme { ProfileScreen(ProfileUiState(), onEvent = {}) }
}

@VytaPreviews
@Composable
private fun ProfileSyncingPreview() {
    VytaTheme {
        ProfileScreen(
            previewState(SyncSectionState.Pending(3, LastSyncAge.Minutes(5))).copy(syncing = true),
            onEvent = {},
        )
    }
}

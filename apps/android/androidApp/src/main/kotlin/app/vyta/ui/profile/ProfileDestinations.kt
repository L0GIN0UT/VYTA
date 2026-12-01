package app.vyta.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import app.vyta.shared.presentation.profile.ChangePasswordEffect
import app.vyta.shared.presentation.profile.ChangePasswordViewModel
import app.vyta.shared.presentation.profile.ProfileEffect
import app.vyta.shared.presentation.profile.ProfileViewModel
import app.vyta.ui.nav.ComingSoonFeature
import app.vyta.ui.nav.ProfileRoute
import app.vyta.ui.nav.TabRoot
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.settings.AboutAppRoot
import app.vyta.ui.settings.AboutAppRoute
import app.vyta.ui.settings.DeleteAccountSheetRoot
import app.vyta.ui.settings.DeleteAccountSheetRoute
import app.vyta.ui.settings.EditAboutRoot
import app.vyta.ui.settings.EditAboutRoute
import app.vyta.ui.settings.EditGoalRoot
import app.vyta.ui.settings.EditGoalRoute
import app.vyta.ui.settings.ExportSheetRoot
import app.vyta.ui.settings.ExportSheetRoute
import app.vyta.ui.settings.MealsSettingsRoot
import app.vyta.ui.settings.MealsSettingsRoute
import app.vyta.ui.settings.ProteinSheetRoot
import app.vyta.ui.settings.ProteinSheetRoute
import app.vyta.ui.settings.RemindersRoot
import app.vyta.ui.settings.RemindersRoute
import app.vyta.ui.settings.WaterSheetRoot
import app.vyta.ui.settings.WaterSheetRoute
import kotlinx.coroutines.flow.Flow
import org.koin.compose.viewmodel.koinViewModel

/** The profile tab and the change-password flow pushed from it. */
fun NavGraphBuilder.profileDestinations(navigator: VytaNavigator) {
    composable<ProfileRoute> { TabRoot { ProfileRoot(navigator) } }
    composable<ChangePasswordRoute> { ChangePasswordRoot(navigator) }
    composable<EditGoalRoute> { EditGoalRoot(onBack = navigator::back, onAbout = { navigator.open(EditAboutRoute) }) }
    composable<EditAboutRoute> { EditAboutRoot(onBack = navigator::back, onOpenProgress = navigator::openProgress) }
    composable<MealsSettingsRoute> { MealsSettingsRoot(onBack = navigator::back) }
    composable<RemindersRoute> {
        RemindersRoot(
            onBack = navigator::back,
            onPhotoSoon = { navigator.openComingSoon(ComingSoonFeature.PHOTO) },
        )
    }
    composable<AboutAppRoute> { AboutAppRoot(onBack = navigator::back) }
    dialog<ProteinSheetRoute>(dialogProperties = SheetDialog) { ProteinSheetRoot(onDismiss = navigator::back) }
    dialog<WaterSheetRoute>(dialogProperties = SheetDialog) { WaterSheetRoot(onDismiss = navigator::back) }
    dialog<ExportSheetRoute>(dialogProperties = SheetDialog) { ExportSheetRoot(onDismiss = navigator::back) }
    dialog<DeleteAccountSheetRoute>(dialogProperties = SheetDialog) {
        DeleteAccountSheetRoot(onDismiss = navigator::back, onExport = { navigator.open(ExportSheetRoute) })
    }
}

/** The dialog window is empty; the sheet draws its own scrim and surface above the previous screen. */
private val SheetDialog = DialogProperties(usePlatformDefaultWidth = false)

@Composable
private fun ProfileRoot(navigator: VytaNavigator) {
    val viewModel = koinViewModel<ProfileViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentNavigator by rememberUpdatedState(navigator)
    ResumedEffects(viewModel.effects) { effect ->
        when (effect) {
            ProfileEffect.EditGoal -> currentNavigator.open(EditGoalRoute)
            ProfileEffect.EditProtein -> currentNavigator.open(ProteinSheetRoute)
            ProfileEffect.EditWater -> currentNavigator.open(WaterSheetRoute)
            ProfileEffect.PhotoSoon -> currentNavigator.openComingSoon(ComingSoonFeature.PHOTO)
            ProfileEffect.Meals -> currentNavigator.open(MealsSettingsRoute)
            ProfileEffect.Reminders -> currentNavigator.open(RemindersRoute)
            ProfileEffect.Export -> currentNavigator.open(ExportSheetRoute)
            ProfileEffect.About -> currentNavigator.open(AboutAppRoute)
            ProfileEffect.DeleteAccount -> currentNavigator.open(DeleteAccountSheetRoute)
            ProfileEffect.Progress -> currentNavigator.openProgress()
            ProfileEffect.ChangePassword -> currentNavigator.openChangePassword()
            ProfileEffect.Admin -> currentNavigator.openComingSoon(ComingSoonFeature.ADMIN)
        }
    }
    ProfileScreen(state = state, onEvent = viewModel::onEvent)
    state.signOut?.let { SignOutDialogHost(it, viewModel::onEvent) }
}

@Composable
private fun ChangePasswordRoot(navigator: VytaNavigator) {
    val viewModel = koinViewModel<ChangePasswordViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentNavigator by rememberUpdatedState(navigator)
    ResumedEffects(viewModel.effects) { effect ->
        when (effect) {
            ChangePasswordEffect.Finished, ChangePasswordEffect.Leave -> currentNavigator.back()
        }
    }
    SecureWindowEffect()
    ChangePasswordScreen(state = state, onEvent = viewModel::onEvent)
}

/**
 * Handles one-shot effects only while the screen is RESUMED: an effect that arrives in the background waits in the
 * ViewModel's buffered channel, so it never opens a screen over a paused one and is not run twice after a return.
 */
@Composable
internal fun <T> ResumedEffects(effects: Flow<T>, onEffect: (T) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val handler by rememberUpdatedState(onEffect)
    LaunchedEffect(effects, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            effects.collect { handler(it) }
        }
    }
}

/**
 * Passwords and the e-mailed code are on screen: no screenshots, screen recording or recent-apps thumbnail while
 * this route is shown. The flag is removed again when the route leaves.
 */
@Composable
private fun SecureWindowEffect() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

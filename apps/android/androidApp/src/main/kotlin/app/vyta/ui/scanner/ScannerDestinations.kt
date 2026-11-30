package app.vyta.ui.scanner

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.vyta.shared.presentation.scanner.ScannerArgs
import app.vyta.shared.presentation.scanner.ScannerEffect
import app.vyta.shared.presentation.scanner.ScannerEvent
import app.vyta.shared.presentation.scanner.ScannerViewModel
import app.vyta.shared.scanner.CameraAccess
import app.vyta.shared.scanner.PixelRect
import app.vyta.ui.auth.CollectEffects
import app.vyta.ui.food.confirmHaptic
import app.vyta.ui.nav.ScannerRoute
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** The camera scanner. */
fun NavGraphBuilder.scannerDestinations(navigator: VytaNavigator) {
    composable<ScannerRoute> { entry -> ScannerDestination(entry, navigator) }
}

@Composable
private fun ScannerDestination(entry: NavBackStackEntry, navigator: VytaNavigator) {
    val route = entry.toRoute<ScannerRoute>()
    val date = LocalDate.parse(route.date)
    val viewModel = koinViewModel<ScannerViewModel> { parametersOf(ScannerArgs(date, route.slotKey)) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val host = koinInject<ScannerCameraHost>()
    val view = LocalView.current
    val onEvent = viewModel::onEvent

    val viewfinder = remember { mutableStateOf<PixelRect?>(null) }
    var torchAvailable by remember { mutableStateOf(false) }
    // The camera says whether the torch is on; "wanted" only carries the user's tap to it.
    var torchOn by remember { mutableStateOf(false) }
    var torchWanted by remember { mutableStateOf(false) }
    // Reading waits for a resumed screen, and a sheet kept while the manual form was open goes once we are back.
    val resumed =
        LocalLifecycleOwner.current.lifecycle
            .currentStateAsState()
            .value
            .isAtLeast(Lifecycle.State.RESUMED)
    var leftForForm by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (leftForForm) {
            leftForForm = false
            onEvent(ScannerEvent.DismissSheet)
        }
        onPauseOrDispose {}
    }

    SystemBarIcons(cameraShown = state.showsCameraLayer())
    val permission = rememberCameraPermission(state.access, onEvent)
    BackHandler(enabled = state.manual != null) { onEvent(ScannerEvent.CloseManualCode) }
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            ScannerEffect.ScanSucceeded -> {
                view.scanSuccessHaptic()
            }

            ScannerEffect.Logged -> {
                view.confirmHaptic()
                navigator.backToDiary()
            }

            is ScannerEffect.OpenCard -> {
                navigator.openProduct(effect.foodId, date, effect.slotKey)
            }

            is ScannerEffect.OpenManualFood -> {
                // Only a form that really opened takes the sheet down on return; an ignored call leaves it as is.
                val opened = navigator.openManualFood(date, effect.slotKey, effect.prefill, effect.review)
                if (opened) leftForForm = true
            }
        }
    }
    val session =
        CameraSession(
            analyzing = state.analyzing && resumed,
            torchWanted = torchWanted,
            attempt = state.cameraAttempt,
            viewfinderInWindow = viewfinder,
            onOutcome = { onEvent(ScannerEvent.Scanned(it)) },
            onTorchAvailable = { torchAvailable = it },
            onTorchState = {
                torchOn = it
                torchWanted = it
            },
            onFailure = { onEvent(ScannerEvent.CameraFailed) },
        )
    ScannerScreen(
        state = state,
        torch = TorchUi(available = torchAvailable, on = torchOn),
        onEvent = onEvent,
        actions =
            ScannerActions(
                onClose = navigator::back,
                onTorch = { torchWanted = !torchOn },
                onAllowCamera = permission.request,
                onOpenSettings = permission.openSettings,
                onViewfinder = { viewfinder.value = it },
            ),
        camera = { modifier -> host.Camera(session, modifier) },
    )
}

/** What the permission flow gives the screen. */
private class CameraPermission(
    val request: () -> Unit,
    val openSettings: () -> Unit,
)

/**
 * The camera permission: the system dialog on the first visit and on "Разрешить", a re-check every time the screen
 * comes back (the user may have switched it on in the app settings), and the way to those settings.
 */
@Composable
private fun rememberCameraPermission(access: CameraAccess, onEvent: (ScannerEvent) -> Unit): CameraPermission {
    val context = LocalContext.current
    val activity = context.findActivity()
    val latest = rememberUpdatedState(onEvent)

    fun rationale() =
        activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA) } == true
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            latest.value(ScannerEvent.PermissionResult(granted, rationale()))
        }
    val request = {
        latest.value(ScannerEvent.PermissionRequested)
        launcher.launch(Manifest.permission.CAMERA)
    }
    LifecycleResumeEffect(Unit) {
        latest.value(context.cameraStatus(rationale()))
        onPauseOrDispose {}
    }
    // The first visit asks at once; every later refusal waits for the user's "Разрешить".
    LaunchedEffect(access) { if (access == CameraAccess.NEEDS_REQUEST) request() }
    return remember(context) {
        CameraPermission(request = request, openSettings = { context.openAppSettings() })
    }
}

private fun Context.cameraStatus(shouldShowRationale: Boolean): ScannerEvent.CameraStatus =
    ScannerEvent.CameraStatus(
        hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        granted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        shouldShowRationale = shouldShowRationale,
    )

/** The settings of this app; on a phone without that screen, the general settings. */
private fun Context.openAppSettings() {
    val details =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(details)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

/**
 * Status bar icons: light on the always-dark camera, otherwise by the app theme (dark icons on a light screen), and
 * back to what they were when the scanner goes.
 */
@Composable
private fun SystemBarIcons(cameraShown: Boolean) {
    val view = LocalView.current
    val dark = VytaTheme.colors.isDark
    DisposableEffect(view, cameraShown, dark) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = !cameraShown && !dark
        onDispose { if (before != null) controller.isAppearanceLightStatusBars = before }
    }
}

/** A code was read: CONFIRM where the system has it (API 30+), a keyboard tap on older phones. */
private fun View.scanSuccessHaptic() {
    val constant =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
    performHapticFeedback(constant)
}

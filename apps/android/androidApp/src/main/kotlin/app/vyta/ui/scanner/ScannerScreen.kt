package app.vyta.ui.scanner

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.scanner.ScannerEvent
import app.vyta.shared.presentation.scanner.ScannerUiState
import app.vyta.shared.scanner.CameraAccess
import app.vyta.shared.scanner.PixelRect
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaDarkColors
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** The torch button: shown only when the phone has a flash. */
data class TorchUi(
    val available: Boolean = false,
    val on: Boolean = false,
)

/** Everything the screen can ask its host to do; previews and tests pass no-ops. */
class ScannerActions(
    val onClose: () -> Unit,
    val onTorch: () -> Unit,
    val onAllowCamera: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onViewfinder: (PixelRect) -> Unit,
) {
    companion object {
        val None = ScannerActions({}, {}, {}, {}, {})
    }
}

private const val LARGE_TEXT_SCALE = 1.5f
private const val HINT_SCRIM_ALPHA = 0.80f

/** The gradient is at full strength from here down, so the subtitle sits on at least 80 % black. */
private const val HINT_RAMP_END = 0.25f
private const val CORNER_TINT_MILLIS = 200
private const val CHROME_ALPHA = 0.16f

/**
 * The scanner: the camera with a viewfinder, or the screen that explains why there is none; the answer for a read
 * code is a sheet on top; typing a code replaces all of it. Stateless: [camera] draws the live preview (nothing in
 * previews and tests), everything else comes from [state].
 */
@Composable
fun ScannerScreen(
    state: ScannerUiState,
    torch: TorchUi,
    onEvent: (ScannerEvent) -> Unit,
    actions: ScannerActions,
    modifier: Modifier = Modifier,
    camera: @Composable (Modifier) -> Unit = {},
) {
    Box(modifier = modifier.fillMaxSize().testTag(ScannerTags.SCREEN)) {
        val manual = state.manual
        if (manual != null) {
            ManualCodeScreen(
                state = manual,
                onChange = { onEvent(ScannerEvent.ManualCodeChanged(it)) },
                onFind = { onEvent(ScannerEvent.SubmitManualCode) },
                onBack = { onEvent(ScannerEvent.CloseManualCode) },
            )
        } else {
            ScannerBase(state, torch, onEvent, actions, camera)
        }
        ScannerSheetHost(state.sheet, onEvent, context = state.context)
    }
}

/** Which full-screen explanation replaces the camera, if any. */
private fun ScannerUiState.status(): ScannerStatus? =
    when {
        access == CameraAccess.NO_CAMERA -> ScannerStatus.NO_CAMERA
        access == CameraAccess.DENIED -> ScannerStatus.PERMISSION
        access == CameraAccess.PERMANENTLY_DENIED -> ScannerStatus.PERMISSION_SETTINGS
        cameraError -> ScannerStatus.CAMERA_ERROR
        else -> null
    }

/** The always-dark camera layer is on screen (not an explanation, not the typed-code screen). */
internal fun ScannerUiState.showsCameraLayer(): Boolean = manual == null && status() == null

@Composable
private fun ScannerBase(
    state: ScannerUiState,
    torch: TorchUi,
    onEvent: (ScannerEvent) -> Unit,
    actions: ScannerActions,
    camera: @Composable (Modifier) -> Unit,
) {
    val openManual = { onEvent(ScannerEvent.OpenManualCode) }
    val status = state.status()
    if (status == null) {
        CameraLayer(state, torch, onEvent, actions, camera)
    } else {
        ScannerStatusScreen(
            status = status,
            onPrimary =
                when (status) {
                    ScannerStatus.PERMISSION -> {
                        actions.onAllowCamera
                    }

                    ScannerStatus.PERMISSION_SETTINGS -> {
                        actions.onOpenSettings
                    }

                    else -> {
                        { onEvent(ScannerEvent.RetryCamera) }
                    }
                },
            onManual = openManual,
            onClose = actions.onClose,
        )
    }
}

/** The camera screen is always dark, whatever the app theme: a viewfinder on a light screen glares. */
@Composable
private fun CameraLayer(
    state: ScannerUiState,
    torch: TorchUi,
    onEvent: (ScannerEvent) -> Unit,
    actions: ScannerActions,
    camera: @Composable (Modifier) -> Unit,
) {
    VytaTheme(darkTheme = true) {
        val colors = VytaTheme.colors
        var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var frame by remember { mutableStateOf<Rect?>(null) }
        // The corners take the accent while a code is being answered: a quiet "got it" (still when animations are off).
        val read = state.access == CameraAccess.GRANTED && !state.analyzing && !state.cameraError
        val cornerColor by animateColorAsState(
            if (read) colors.accent else colors.ink,
            if (LocalReduceMotion.current) snap() else tween(CORNER_TINT_MILLIS),
            label = "corners",
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.bg)
                    .onGloballyPositioned { root = it },
        ) {
            if (state.access == CameraAccess.GRANTED) camera(Modifier.fillMaxSize().testTag(ScannerTags.CAMERA))
            frame?.let { ViewfinderScrim(it) }
            // The bottom inset is taken inside the hint block, so its dark gradient runs under the navigation bar too.
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ),
            ) {
                TopRow(torch, actions)
                if (state.offline) {
                    VytaBanner(
                        text = stringResource(R.string.scanner_offline),
                        modifier =
                            Modifier
                                .padding(
                                    start = VytaSpacing.L,
                                    end = VytaSpacing.L,
                                    top = VytaSpacing.M,
                                ).testTag(ScannerTags.OFFLINE),
                    )
                }
                Viewfinder(
                    modifier = Modifier.weight(1f),
                    cornerColor = cornerColor,
                    onBounds = { coordinates ->
                        frame = root?.takeIf { it.isAttached }?.localBoundingBoxOf(coordinates)
                        actions.onViewfinder(coordinates.boundsInWindow().toPixelRect())
                    },
                )
                // The hint sits on what the camera sees: a gradient to 80 % black keeps it readable on bright shelves.
                val darken = MaterialTheme.colorScheme.scrim.copy(alpha = HINT_SCRIM_ALPHA)
                Column(
                    Modifier
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                HINT_RAMP_END to darken,
                                1f to darken,
                            ),
                        ).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                ) {
                    Hint()
                    ManualButton { onEvent(ScannerEvent.OpenManualCode) }
                    Box(Modifier.height(VytaSpacing.L))
                }
            }
        }
    }
}

private fun Rect.toPixelRect() = PixelRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())

@Composable
private fun Hint() {
    val colors = VytaTheme.colors
    val large = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Xxl, vertical = VytaSpacing.M),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            stringResource(R.string.scanner_hint),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        // At large text sizes the second line would push the buttons off the screen (as in the mockup).
        if (!large) {
            Text(
                stringResource(R.string.scanner_hint_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ManualButton(onClick: () -> Unit) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = VytaSpacing.L)
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Button)
                .background(colors.ink.copy(alpha = CHROME_ALPHA))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.Xl, vertical = VytaSpacing.S)
                .testTag(ScannerTags.MANUAL_BUTTON),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_ph_keyboard),
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(24.dp),
        )
        Text(
            stringResource(R.string.scanner_manual),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
    }
}

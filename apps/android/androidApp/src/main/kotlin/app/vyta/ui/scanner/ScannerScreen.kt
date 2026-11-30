package app.vyta.ui.scanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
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

private const val SCRIM_ALPHA = 0.62f
private const val LARGE_TEXT_SCALE = 1.5f
private const val CHROME_ALPHA = 0.16f
private val FrameMaxHeight = 200.dp
private val FrameMinAreaHeight = 160.dp
private val FrameInset = 45.dp
private val FrameCorner = 24.dp
private val CornerArm = 40.dp
private val CornerStroke = 4.dp
private val LineInset = 20.dp
private val LineHeight = 2.dp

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
        ScannerSheetHost(state.sheet, onEvent)
    }
}

@Composable
private fun ScannerBase(
    state: ScannerUiState,
    torch: TorchUi,
    onEvent: (ScannerEvent) -> Unit,
    actions: ScannerActions,
    camera: @Composable (Modifier) -> Unit,
) {
    val openManual = { onEvent(ScannerEvent.OpenManualCode) }
    val status =
        when {
            state.access == CameraAccess.NO_CAMERA -> ScannerStatus.NO_CAMERA
            state.access == CameraAccess.DENIED -> ScannerStatus.PERMISSION
            state.access == CameraAccess.PERMANENTLY_DENIED -> ScannerStatus.PERMISSION_SETTINGS
            state.cameraError -> ScannerStatus.CAMERA_ERROR
            else -> null
        }
    if (status == null) {
        CameraLayer(state, torch, onEvent, actions, camera)
    } else {
        ScannerStatusScreen(
            status = status,
            onPrimary =
                when (status) {
                    ScannerStatus.PERMISSION -> actions.onAllowCamera
                    ScannerStatus.PERMISSION_SETTINGS -> actions.onOpenSettings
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
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.bg)
                    .onGloballyPositioned { root = it },
        ) {
            if (state.access == CameraAccess.GRANTED) camera(Modifier.fillMaxSize().testTag(ScannerTags.CAMERA))
            frame?.let { ViewfinderScrim(it) }
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TopRow(torch, actions)
                if (state.offline) {
                    VytaBanner(
                        text = stringResource(R.string.scanner_offline),
                        modifier = Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M).testTag(ScannerTags.OFFLINE),
                    )
                }
                Viewfinder(
                    modifier = Modifier.weight(1f),
                    onBounds = { coordinates ->
                        frame = root?.takeIf { it.isAttached }?.localBoundingBoxOf(coordinates)
                        actions.onViewfinder(coordinates.boundsInWindow().toPixelRect())
                    },
                )
                Hint()
                ManualButton { onEvent(ScannerEvent.OpenManualCode) }
                Box(Modifier.height(VytaSpacing.L))
            }
        }
    }
}

private fun Rect.toPixelRect() = PixelRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())

@Composable
private fun TopRow(torch: TorchUi, actions: ScannerActions) {
    val colors = VytaTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = VytaSpacing.M, end = VytaSpacing.M, top = VytaSpacing.L),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ChromeButton(R.drawable.ic_ph_x, stringResource(R.string.scanner_close), actions.onClose, ScannerTags.CLOSE)
        Text(
            stringResource(R.string.scanner_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        if (torch.available) {
            ChromeButton(
                icon = R.drawable.ic_ph_flashlight,
                description = stringResource(if (torch.on) R.string.scanner_torch_off else R.string.scanner_torch_on),
                onClick = actions.onTorch,
                tag = ScannerTags.TORCH,
            )
        } else {
            // Keeps the title centred.
            Box(Modifier.size(VytaSpacing.MinTouchTarget))
        }
    }
}

/** A round 48 dp button on the camera picture: translucent white, readable on any image. */
@Composable
private fun ChromeButton(icon: Int, description: String, onClick: () -> Unit, tag: String) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .background(colors.ink.copy(alpha = CHROME_ALPHA))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = colors.ink, modifier = Modifier.size(24.dp))
    }
}

/** The frame the code goes into. Reports its position so the scrim and the decoder use exactly this area. */
@Composable
private fun Viewfinder(modifier: Modifier, onBounds: (LayoutCoordinates) -> Unit) {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.scanner_viewfinder)
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().heightIn(min = FrameMinAreaHeight).padding(horizontal = FrameInset, vertical = VytaSpacing.S),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(minOf(FrameMaxHeight, maxHeight))
                    .onGloballyPositioned(onBounds)
                    .semantics { contentDescription = description }
                    .testTag(ScannerTags.VIEWFINDER)
                    .drawBehind { drawFrame(colors.ink, colors.accent) },
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFrame(corner: Color, line: Color) {
    val radius = FrameCorner.toPx()
    val arm = CornerArm.toPx()
    val stroke = CornerStroke.toPx()
    val half = stroke / 2
    val w = size.width
    val h = size.height
    val style = Stroke(width = stroke, cap = StrokeCap.Butt)
    listOf(
        Triple(Offset(half, half), 1f, 1f),
        Triple(Offset(w - half, half), -1f, 1f),
        Triple(Offset(half, h - half), 1f, -1f),
        Triple(Offset(w - half, h - half), -1f, -1f),
    ).forEach { (c, dx, dy) ->
        val path =
            Path().apply {
                moveTo(c.x + dx * arm, c.y)
                lineTo(c.x + dx * radius, c.y)
                quadraticTo(c.x, c.y, c.x, c.y + dy * radius)
                lineTo(c.x, c.y + dy * arm)
            }
        drawPath(path, corner, style = style)
    }
    val inset = LineInset.toPx()
    drawRoundRect(
        color = line,
        topLeft = Offset(inset, h / 2 - LineHeight.toPx() / 2),
        size = Size(w - 2 * inset, LineHeight.toPx()),
        cornerRadius = CornerRadius(LineHeight.toPx() / 2),
    )
}

/** Darkens everything but the frame, so the eye (and the decoder's crop) goes to the right place. */
@Composable
private fun ViewfinderScrim(frame: Rect) {
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA)
    val radius = FrameCorner
    Canvas(Modifier.fillMaxSize()) {
        val hole = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(radius.toPx()))) }
        clipPath(hole, clipOp = ClipOp.Difference) { drawRect(scrim) }
    }
}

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
        Icon(painterResource(R.drawable.ic_ph_keyboard), contentDescription = null, tint = colors.ink, modifier = Modifier.size(24.dp))
        Text(
            stringResource(R.string.scanner_manual),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
    }
}

internal val CameraBackdropColor: Color get() = VytaDarkColors.bg

package app.vyta.ui.scanner

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** The four full-screen states of the scanner that are not the camera. */
enum class ScannerStatus { PERMISSION, PERMISSION_SETTINGS, NO_CAMERA, CAMERA_ERROR }

private val BadgeSize = 64.dp
private val BadgeIcon = 32.dp
private val CornersSize = 88.dp
private val CornerArm = 22.dp
private val CornerStroke = 3.dp
private val CornerRadius = 10.dp

/**
 * Permission explanation, "open settings", no camera, camera error: an icon in scanner corners, a title, a sentence,
 * the main action and (except without a camera) "Ввести код вручную". Stateless; [close] leaves the scanner.
 */
@Composable
fun ScannerStatusScreen(
    status: ScannerStatus,
    onPrimary: () -> Unit,
    onManual: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val content = status.content()
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag(content.tag),
    ) {
        ScannerCloseButton(onClose, Modifier.padding(start = VytaSpacing.S, top = VytaSpacing.S))
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.Xxl),
            verticalArrangement = Arrangement.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                CornerBadge(content.icon, isError = status == ScannerStatus.CAMERA_ERROR)
                Text(
                    stringResource(content.title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(content.body), style = MaterialTheme.typography.bodyLarge, color = colors.sec)
            }
        }
        HorizontalDivider(color = colors.dockLine)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .reportsBottomObstruction()
                    .navigationBarsPadding()
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            VytaPrimaryButton(
                text = stringResource(content.primary),
                onClick = if (status == ScannerStatus.NO_CAMERA) onManual else onPrimary,
                modifier = Modifier.fillMaxWidth().testTag(ScannerTags.STATUS_PRIMARY),
            )
            if (status != ScannerStatus.NO_CAMERA) {
                VytaOutlineButton(
                    text = stringResource(R.string.scanner_manual),
                    onClick = onManual,
                    modifier = Modifier.fillMaxWidth().testTag(ScannerTags.STATUS_MANUAL),
                )
            }
        }
    }
}

private class StatusContent(
    val tag: String,
    @DrawableRes val icon: Int,
    val title: Int,
    val body: Int,
    val primary: Int,
)

private fun ScannerStatus.content(): StatusContent =
    when (this) {
        ScannerStatus.PERMISSION -> {
            StatusContent(
                ScannerTags.STATUS_PERMISSION,
                R.drawable.ic_ph_camera,
                R.string.scanner_permission_title,
                R.string.scanner_permission_body,
                R.string.scanner_permission_allow,
            )
        }

        ScannerStatus.PERMISSION_SETTINGS -> {
            StatusContent(
                ScannerTags.STATUS_SETTINGS,
                R.drawable.ic_ph_camera,
                R.string.scanner_settings_title,
                R.string.scanner_settings_body,
                R.string.scanner_settings_open,
            )
        }

        ScannerStatus.NO_CAMERA -> {
            StatusContent(
                ScannerTags.STATUS_NO_CAMERA,
                R.drawable.ic_ph_camera,
                R.string.scanner_no_camera_title,
                R.string.scanner_no_camera_body,
                R.string.scanner_manual,
            )
        }

        ScannerStatus.CAMERA_ERROR -> {
            StatusContent(
                ScannerTags.STATUS_CAMERA_ERROR,
                R.drawable.ic_ph_warning_circle,
                R.string.scanner_camera_error_title,
                R.string.scanner_camera_error_body,
                R.string.scanner_retry,
            )
        }
    }

/** A round badge inside four viewfinder corners: "the camera" as one picture. */
@Composable
private fun CornerBadge(
    @DrawableRes icon: Int,
    isError: Boolean,
) {
    val colors = VytaTheme.colors
    val cornerColor = if (isError) colors.sec else colors.accentText
    Box(modifier = Modifier.size(CornersSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { drawCorners(cornerColor) }
        Box(
            modifier =
                Modifier
                    .size(BadgeSize)
                    .clip(CircleShape)
                    .background(if (isError) colors.surf2 else colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = if (isError) colors.error else colors.accentText,
                modifier = Modifier.size(BadgeIcon),
            )
        }
    }
}

private fun DrawScope.drawCorners(color: Color) {
    val arm = CornerArm.toPx()
    val stroke = CornerStroke.toPx()
    val radius = CornerRadius.toPx()
    val half = stroke / 2
    val width = size.width
    val height = size.height
    val style = Stroke(width = stroke, cap = StrokeCap.Butt)
    listOf(
        Triple(Offset(half, half), 1f, 1f),
        Triple(Offset(width - half, half), -1f, 1f),
        Triple(Offset(half, height - half), 1f, -1f),
        Triple(Offset(width - half, height - half), -1f, -1f),
    ).forEach { (corner, dx, dy) ->
        val path =
            Path().apply {
                moveTo(corner.x + dx * arm, corner.y)
                lineTo(corner.x + dx * radius, corner.y)
                quadraticTo(corner.x, corner.y, corner.x, corner.y + dy * radius)
                lineTo(corner.x, corner.y + dy * arm)
            }
        drawPath(path, color, style = style)
    }
}

/** The close (✕) button of the scanner screens: 48 dp, on the screen background. */
@Composable
internal fun ScannerCloseButton(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = VytaTheme.colors.ink,
) {
    val description = stringResource(R.string.scanner_status_close)
    Box(
        modifier =
            modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClose)
                .semantics { contentDescription = description }
                .testTag(ScannerTags.CLOSE),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_ph_x),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

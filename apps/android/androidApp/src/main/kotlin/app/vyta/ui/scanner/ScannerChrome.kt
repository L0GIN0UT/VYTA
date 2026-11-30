package app.vyta.ui.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val CHROME_ALPHA = 0.16f

@Composable
internal fun TopRow(torch: TorchUi, actions: ScannerActions) {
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
            TorchButton(torch.on, actions.onTorch)
        } else {
            // Keeps the title centred.
            Box(Modifier.size(VytaSpacing.MinTouchTarget))
        }
    }
}

/**
 * The torch switch: a fixed name ("Фонарик") with its on/off state, and a filled accent look when it is on, so the
 * state is visible without relying on the icon alone.
 */
@Composable
private fun TorchButton(on: Boolean, onToggle: () -> Unit) {
    val colors = VytaTheme.colors
    val label = stringResource(R.string.scanner_torch)
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .background(if (on) colors.accent else colors.ink.copy(alpha = CHROME_ALPHA))
                .toggleable(value = on, role = Role.Switch) { onToggle() }
                .semantics { contentDescription = label }
                .testTag(ScannerTags.TORCH),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_ph_flashlight),
            contentDescription = null,
            tint = if (on) colors.onAccent else colors.ink,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** A round 48 dp button on the camera picture: translucent white, readable on any image. */
@Composable
private fun ChromeButton(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    tag: String,
) {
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

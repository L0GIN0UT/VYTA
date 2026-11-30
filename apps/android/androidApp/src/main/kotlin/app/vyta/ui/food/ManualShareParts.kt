package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.food.ManualFoodEvent
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val SWITCH_CARD_HEIGHT = 64.dp

/**
 * "Предложить в общий каталог": off by default, so a new food stays private. One switch node (label and helper are
 * its description), at least 64 dp tall, the whole row is the touch target.
 */
@Composable
internal fun ShareSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val label = stringResource(R.string.share_switch_label)
    val helper = stringResource(R.string.share_switch_helper)
    val on = stringResource(R.string.state_on)
    val off = stringResource(R.string.state_off)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = SWITCH_CARD_HEIGHT)
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .semantics { stateDescription = if (checked) on else off }
                .padding(start = VytaSpacing.L, end = VytaSpacing.M, top = VytaSpacing.S, bottom = VytaSpacing.S)
                .testTag(FoodTags.MANUAL_SHARE_SWITCH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            Text(helper, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
        // The row itself is the switch for accessibility; the visual control is decoration.
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.clearAndSetSemantics {},
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.onAccent,
                    checkedTrackColor = colors.accent,
                    uncheckedThumbColor = colors.line,
                    uncheckedTrackColor = Color.Transparent,
                    uncheckedBorderColor = colors.line,
                ),
        )
    }
}

/** The consent before a food is saved as offered to everyone. */
@Composable
internal fun ShareConsentDialog(open: Boolean, onEvent: (ManualFoodEvent) -> Unit) {
    if (!open) return
    VytaConfirmDialog(
        title = stringResource(R.string.share_consent_title),
        message = stringResource(R.string.share_consent_body),
        onDismiss = { onEvent(ManualFoodEvent.DismissShareConsent) },
        primary =
            VytaDialogAction(stringResource(R.string.share_consent_confirm)) {
                onEvent(ManualFoodEvent.ConfirmShareConsent)
            },
        cancel =
            VytaDialogAction(stringResource(R.string.share_consent_cancel)) {
                onEvent(ManualFoodEvent.DismissShareConsent)
            },
        modifier = Modifier.testTag(FoodTags.SHARE_DIALOG),
    )
}

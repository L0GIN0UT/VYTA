package app.vyta.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaSpinAngle

private val BusyIconSize = 22.dp

/** Top bar, scrolling content and an opaque docked bar for the one action; shared by the three steps. */
@Composable
internal fun PasswordStepLayout(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).testTag(PasswordTags.SCREEN),
    ) {
        VytaTopBar(onBack = onBack)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = VytaSpacing.L),
            content = content,
        )
        HorizontalDivider(color = colors.dockLine)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.bg)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            content = bottom,
        )
    }
}

@Composable
internal fun StepHeader(title: String, subtitle: AnnotatedString?) {
    Column(
        modifier = Modifier.padding(start = VytaSpacing.Xl, end = VytaSpacing.Xl, top = VytaSpacing.Xs),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = VytaTheme.colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        if (subtitle != null) {
            Text(text = subtitle, style = MaterialTheme.typography.bodyLarge, color = VytaTheme.colors.sec)
        }
    }
}

/**
 * The docked action. Off, it says why above the button; busy (a request is out), it keeps the accent fill with a
 * spinning icon and the verb of what is happening, never a grey "disabled" look that would read as broken.
 */
@Composable
internal fun ColumnScope.PasswordCta(
    label: String,
    enabled: Boolean,
    why: String?,
    busyLabel: String?,
    onClick: () -> Unit,
) {
    if (busyLabel != null) {
        PasswordBusyButton(label = busyLabel, modifier = Modifier.fillMaxWidth().testTag(PasswordTags.CTA))
        return
    }
    if (!enabled && why != null) {
        Text(
            text = why,
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
    VytaPrimaryButton(
        text = label,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag(PasswordTags.CTA),
        enabled = enabled,
        disabledReason = why,
    )
}

/** A running request on the primary button: accent fill, spinning icon, a live "Проверяем…". */
@Composable
internal fun PasswordBusyButton(label: String, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val angle = rememberVytaSpinAngle()
    Row(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Button)
                .background(colors.accent)
                .padding(horizontal = VytaSpacing.Xxl)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_spinner),
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(BusyIconSize).graphicsLayer { rotationZ = angle.value },
        )
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = colors.onAccent)
    }
}

package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaColors
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private enum class ButtonKind { Primary, Secondary, Outline }

private val OutlineWidth = 1.5.dp
private val SecondaryBorderWidth = 1.dp
private val DockLabelSize = 15.sp
private val IconSize = 22.dp
private val PrimaryIconSize = 24.dp
private val ContentPadding = 18.dp

/** Filled accent button: the one primary action on a screen. Text names the action ("Записать в обед"). */
@Composable
fun VytaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Large,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
) = VytaButton(ButtonKind.Primary, text, onClick, modifier, size, enabled, leadingIcon)

/** Quiet filled button (surf2) for alternatives next to the primary action. */
@Composable
fun VytaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Medium,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
) = VytaButton(ButtonKind.Secondary, text, onClick, modifier, size, enabled, leadingIcon)

/** Outlined button for the least prominent actions. The outline passes 3:1 non-text contrast. */
@Composable
fun VytaOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Medium,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
) = VytaButton(ButtonKind.Outline, text, onClick, modifier, size, enabled, leadingIcon)

private fun containerColor(
    kind: ButtonKind,
    enabled: Boolean,
    colors: VytaColors,
): Color =
    when {
        kind == ButtonKind.Outline -> Color.Transparent
        !enabled -> colors.track
        kind == ButtonKind.Primary -> colors.accent
        else -> colors.surf2
    }

private fun contentColor(
    kind: ButtonKind,
    enabled: Boolean,
    colors: VytaColors,
): Color =
    when {
        !enabled -> colors.sec
        kind == ButtonKind.Primary -> colors.onAccent
        else -> colors.ink
    }

private fun outlineModifier(
    kind: ButtonKind,
    enabled: Boolean,
    colors: VytaColors,
): Modifier =
    when {
        kind == ButtonKind.Outline -> {
            Modifier.border(
                BorderStroke(OutlineWidth, if (enabled) colors.line else colors.emptyLine),
                VytaShapes.Button,
            )
        }

        kind == ButtonKind.Secondary && enabled -> {
            Modifier.border(BorderStroke(SecondaryBorderWidth, colors.dockLine), VytaShapes.Button)
        }

        else -> {
            Modifier
        }
    }

@Composable
private fun VytaButton(
    kind: ButtonKind,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    size: VytaButtonSize,
    enabled: Boolean,
    @DrawableRes leadingIcon: Int?,
) {
    val colors = VytaTheme.colors
    val container = containerColor(kind, enabled, colors)
    val content = contentColor(kind, enabled, colors)
    val outline = outlineModifier(kind, enabled, colors)
    val labelStyle =
        when {
            size == VytaButtonSize.Dock -> MaterialTheme.typography.labelMedium.copy(fontSize = DockLabelSize)
            kind == ButtonKind.Primary -> MaterialTheme.typography.labelLarge
            else -> MaterialTheme.typography.labelMedium
        }
    Row(
        modifier =
            modifier
                .heightIn(min = size.height)
                .defaultMinSize(minWidth = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Button)
                .background(container)
                .then(outline)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = ContentPadding),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                painter = painterResource(leadingIcon),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(if (kind == ButtonKind.Primary) PrimaryIconSize else IconSize),
            )
        }
        Text(
            text = text,
            style = labelStyle,
            color = content,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = VytaSpacing.S),
        )
    }
}

@VytaPreviews
@Composable
private fun ButtonsPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            VytaPrimaryButton(text = "Записать в обед", onClick = {}, modifier = Modifier.fillMaxWidth())
            VytaPrimaryButton(
                text = "Записать в обед",
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                enabled = false,
            )
            VytaSecondaryButton(text = "Фото", onClick = {}, leadingIcon = R.drawable.ic_ph_camera)
            VytaSecondaryButton(
                text = "Фото",
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                size = VytaButtonSize.Dock,
                leadingIcon = R.drawable.ic_ph_camera,
            )
            VytaOutlineButton(text = "Поиск", onClick = {}, leadingIcon = R.drawable.ic_ph_magnifying_glass)
            VytaOutlineButton(text = "Поиск", onClick = {}, enabled = false)
        }
    }
}

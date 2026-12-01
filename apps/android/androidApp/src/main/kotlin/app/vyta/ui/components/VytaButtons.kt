@file:Suppress("TooManyFunctions")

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
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
import app.vyta.ui.theme.rememberVytaSpinAngle

private enum class ButtonKind { Primary, Secondary, Outline, Destructive, Text }

private val OutlineWidth = 1.5.dp
private val SecondaryBorderWidth = 1.dp
private val DockMaxLabelSize = 15.sp
private val DockMinLabelSize = 12.sp
private val IconSize = 22.dp
private val PrimaryIconSize = 24.dp
private val ContentPadding = VytaButtonMetrics.ContentPadding
private val DockContentPadding = 4.dp
private val InlineContentPadding = 4.dp
private val DockIconGap = 6.dp
private const val DETAIL_ALPHA = 0.8f

/**
 * Filled accent button: the one primary action on a screen. Text names the action ("Записать в обед").
 * [disabledReason] is spoken as the state of a disabled button, so a screen reader says why it is off; with
 * [showReason] it is also printed (13 sp, secondary) right above the button, so a sighted user is told too.
 *
 * With [busyLabel] the button shows work in progress ("Входим…"): accent fill, a spinning icon and the label as a
 * polite live region; clicks are ignored (the button stays accent, unlike a disabled one, so the screen does not
 * flash).
 */
@Composable
fun VytaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Large,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
    disabledReason: String? = null,
    iconOnlyDescription: String? = null,
    busyLabel: String? = null,
    showReason: Boolean = false,
    detail: String? = null,
) {
    val reason = if (!enabled && busyLabel == null && showReason) disabledReason else null
    // The caller's modifier (width, test tag) stays on the button itself, so its semantics are the button's.
    val button: @Composable () -> Unit = {
        if (busyLabel != null) {
            BusyButton(busyLabel, size, modifier)
        } else {
            VytaButton(
                ButtonKind.Primary,
                text,
                onClick,
                modifier,
                size,
                enabled,
                leadingIcon,
                disabledReason,
                iconOnlyDescription,
                detail = detail,
            )
        }
    }
    if (reason == null) {
        button()
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            button()
        }
    }
}

@Composable
private fun BusyButton(
    label: String,
    size: VytaButtonSize,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val angle = rememberVytaSpinAngle()
    Row(
        modifier =
            modifier
                .heightIn(min = size.height)
                .clip(VytaShapes.Button)
                .background(colors.accent)
                .padding(horizontal = ContentPadding)
                .semantics {
                    // Looks like the pressed button, so it is spoken as a button that cannot be used right now.
                    role = Role.Button
                    disabled()
                    liveRegion = LiveRegionMode.Polite
                },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_spinner),
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(PrimaryIconSize).graphicsLayer { rotationZ = angle.value },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onAccent,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = VytaSpacing.S),
        )
    }
}

/** Quiet filled button (surf2) for alternatives next to the primary action. */
@Composable
fun VytaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Medium,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
    disabledReason: String? = null,
    iconOnlyDescription: String? = null,
) = VytaButton(
    ButtonKind.Secondary,
    text,
    onClick,
    modifier,
    size,
    enabled,
    leadingIcon,
    disabledReason,
    iconOnlyDescription,
)

/** Outlined button for the least prominent actions. The outline passes 3:1 non-text contrast. */
@Composable
fun VytaOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Medium,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
    disabledReason: String? = null,
) = VytaButton(ButtonKind.Outline, text, onClick, modifier, size, enabled, leadingIcon, disabledReason, null)

/** Outlined button for a destructive action ("Выйти без отправки"): error-coloured text, never a red fill. */
@Composable
fun VytaDestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: VytaButtonSize = VytaButtonSize.Medium,
    enabled: Boolean = true,
    disabledReason: String? = null,
) = VytaButton(ButtonKind.Destructive, text, onClick, modifier, size, enabled, null, disabledReason, null)

/**
 * Borderless text action ("Отмена", "Понятно"), 48 dp, accent text. With [inline] the side padding shrinks to 4 dp
 * so a link that sits under a field or a paragraph lines up with the text above it instead of floating 24 dp in.
 */
@Composable
fun VytaTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    inline: Boolean = false,
) = VytaButton(ButtonKind.Text, text, onClick, modifier, VytaButtonSize.Medium, enabled, null, null, null, inline)

private fun containerColor(
    kind: ButtonKind,
    enabled: Boolean,
    colors: VytaColors,
): Color =
    when {
        kind == ButtonKind.Outline || kind == ButtonKind.Text -> {
            Color.Transparent
        }

        // Disabled: a fill that differs from the sheet it usually sits on (dark sheet = surf2, light sheet = surf).
        kind == ButtonKind.Destructive -> {
            if (enabled) {
                Color.Transparent
            } else if (colors.isDark) {
                colors.surf
            } else {
                colors.surf2
            }
        }

        !enabled -> {
            colors.track
        }

        kind == ButtonKind.Primary -> {
            colors.accent
        }

        else -> {
            colors.surf2
        }
    }

private fun contentColor(
    kind: ButtonKind,
    enabled: Boolean,
    colors: VytaColors,
): Color =
    when {
        !enabled -> colors.sec
        kind == ButtonKind.Primary -> colors.onAccent
        kind == ButtonKind.Destructive -> colors.error
        kind == ButtonKind.Text -> colors.accentText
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

        kind == ButtonKind.Destructive && enabled -> {
            Modifier.border(BorderStroke(SecondaryBorderWidth, colors.line), VytaShapes.Button)
        }

        kind == ButtonKind.Secondary && enabled -> {
            Modifier.border(BorderStroke(SecondaryBorderWidth, colors.dockLine), VytaShapes.Button)
        }

        else -> {
            Modifier
        }
    }

@Composable
@Suppress("LongParameterList", "CyclomaticComplexMethod")
private fun VytaButton(
    kind: ButtonKind,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    size: VytaButtonSize,
    enabled: Boolean,
    @DrawableRes leadingIcon: Int?,
    disabledReason: String?,
    iconOnlyDescription: String?,
    inline: Boolean = false,
    detail: String? = null,
) {
    val colors = VytaTheme.colors
    val container = containerColor(kind, enabled, colors)
    val content = contentColor(kind, enabled, colors)
    val outline = outlineModifier(kind, enabled, colors)
    val dock = size == VytaButtonSize.Dock
    val iconOnly = iconOnlyDescription != null && leadingIcon != null
    val labelStyle =
        when {
            dock -> MaterialTheme.typography.labelMedium.copy(fontSize = DockMaxLabelSize)
            kind == ButtonKind.Primary -> VytaButtonMetrics.primaryLabelStyle()
            else -> VytaButtonMetrics.secondaryLabelStyle()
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
                .semantics {
                    if (iconOnly) contentDescription = iconOnlyDescription.orEmpty()
                    if (!enabled && disabledReason != null) stateDescription = disabledReason
                }.padding(
                    horizontal =
                        if (dock) {
                            DockContentPadding
                        } else if (inline) {
                            InlineContentPadding
                        } else {
                            ContentPadding
                        },
                ),
        horizontalArrangement =
            Arrangement.spacedBy(if (dock) DockIconGap else VytaSpacing.S, Alignment.CenterHorizontally),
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
        if (!iconOnly) {
            Text(
                text =
                    buildAnnotatedString {
                        append(text)
                        if (detail != null) {
                            append('\n')
                            // A quieter second line: the consequence of the action, smaller and softer.
                            withStyle(
                                SpanStyle(
                                    fontSize = MaterialTheme.typography.labelSmall.fontSize,
                                    fontWeight = FontWeight.Normal,
                                    color = content.copy(alpha = DETAIL_ALPHA),
                                ),
                            ) { append(detail) }
                        }
                    },
                style = labelStyle,
                color = content,
                textAlign = TextAlign.Center,
                maxLines = if (dock) 1 else Int.MAX_VALUE,
                // Last resort after auto-sizing: an ellipsis, never a hard clip through a letter.
                overflow = if (dock) TextOverflow.Ellipsis else TextOverflow.Clip,
                softWrap = !dock,
                autoSize = if (dock) TextAutoSize.StepBased(DockMinLabelSize, DockMaxLabelSize) else null,
                modifier =
                    Modifier
                        .padding(
                            vertical = VytaSpacing.S,
                        ).then(if (dock) Modifier.weight(1f, fill = false) else Modifier),
            )
        }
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
                disabledReason = "Сначала укажите вес порции",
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
            VytaDestructiveButton(text = "Выйти без отправки", onClick = {}, modifier = Modifier.fillMaxWidth())
            VytaDestructiveButton(
                text = "Выйти без отправки",
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                enabled = false,
            )
            VytaTextButton(text = "Отмена", onClick = {}, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * What a layout needs to predict whether a button label fits (two buttons side by side): the side padding of a
 * regular button and the label styles of the primary and of the other kinds. The buttons use these same values.
 */
object VytaButtonMetrics {
    val ContentPadding: Dp = 24.dp

    @Composable
    fun primaryLabelStyle(): TextStyle = MaterialTheme.typography.labelLarge

    @Composable
    fun secondaryLabelStyle(): TextStyle = MaterialTheme.typography.labelMedium
}

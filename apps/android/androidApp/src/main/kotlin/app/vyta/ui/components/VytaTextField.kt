package app.vyta.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val FieldBorder = 1.5.dp
private val FieldBorderFocused = 2.dp
private val FieldHorizontalPadding = 18.dp
private val LabelInset = VytaSpacing.Xs
private val FieldIconSize = 24.dp
private val MessageIconSize = 16.dp

/** Optional trailing button inside the field (clear, scan, unit switch). Always a 48 dp target. */
data class VytaFieldAction(
    val iconRes: Int,
    val description: String,
    val onClick: () -> Unit,
)

/** Password visibility toggle: the caller owns [shown]; texts name the action the button will perform. */
data class VytaPasswordToggle(
    val shown: Boolean,
    val showDescription: String,
    val hideDescription: String,
    val onToggle: () -> Unit,
)

/**
 * Single-line text field of the auth, onboarding and food forms (56 dp, label above).
 *
 * Stateless: the caller owns [value]. An [errorText] is shown with an icon, never by colour alone, and is
 * exposed to TalkBack as the field error. [contentType] enables autofill (e-mail, password, ...).
 * With [passwordToggle] the text is masked until the toggle is switched.
 */
@Composable
@Suppress("LongParameterList", "CyclomaticComplexMethod")
fun VytaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    errorText: String? = null,
    supportingText: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    contentType: ContentType? = null,
    passwordToggle: VytaPasswordToggle? = null,
    /** Points at the eye with a soft accent fill, e.g. after wrong passwords when a typo is the likeliest cause. */
    passwordToggleHighlighted: Boolean = false,
    trailingAction: VytaFieldAction? = null,
    /** More than 1 lets long values (a product name) wrap onto several lines instead of scrolling sideways. */
    maxLines: Int = 1,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    visualTransformation: VisualTransformation = VisualTransformation.None,
    /** The style of the typed value; the body text by default. */
    valueStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val colors = VytaTheme.colors
    val focused by interactionSource.collectIsFocusedAsState()
    val hasError = errorText != null
    // Resting border is `line` (3.7:1 on the surface), not the decorative `emptyLine`: the field edge is the
    // boundary of an interactive control and must pass 3:1.
    val border =
        when {
            !enabled -> BorderStroke(FieldBorder, colors.emptyLine)
            hasError -> BorderStroke(FieldBorderFocused, colors.error)
            focused -> BorderStroke(FieldBorderFocused, colors.accent)
            else -> BorderStroke(FieldBorder, colors.line)
        }
    // Passwords autofill as a password unless the caller says it is a new one or a numeric one.
    val effectiveContentType = contentType ?: if (passwordToggle != null) ContentType.Password else null
    val masked = passwordToggle != null && !passwordToggle.shown
    val options =
        if (passwordToggle != null) keyboardOptions.copy(keyboardType = KeyboardType.Password) else keyboardOptions
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
            // The label is the field's accessibility name (set on the field itself); reading it twice is noise.
            modifier = Modifier.padding(start = LabelInset).clearAndSetSemantics {},
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = maxLines == 1,
            maxLines = maxLines,
            readOnly = readOnly,
            textStyle = valueStyle.copy(color = if (enabled) colors.ink else colors.sec),
            cursorBrush = SolidColor(colors.accent),
            visualTransformation = if (masked) PasswordVisualTransformation() else visualTransformation,
            keyboardOptions = options,
            keyboardActions = keyboardActions,
            interactionSource = interactionSource,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = label
                        if (errorText != null) error(errorText)
                        if (effectiveContentType != null) this.contentType = effectiveContentType
                    },
            decorationBox = { inner ->
                FieldBox(border = border, enabled = enabled) {
                    Box(modifier = Modifier.weight(1f).padding(vertical = VytaSpacing.S)) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.sec,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    when {
                        passwordToggle != null -> PasswordToggleButton(passwordToggle, passwordToggleHighlighted)
                        trailingAction != null -> FieldActionButton(trailingAction)
                    }
                }
            },
        )
        FieldMessage(errorText = errorText, supportingText = supportingText)
    }
}

@Composable
private fun FieldBox(
    border: BorderStroke,
    enabled: Boolean,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.ButtonLarge)
                .background(if (enabled) colors.surf else colors.surf2, VytaShapes.Button)
                .border(border, VytaShapes.Button)
                .padding(start = FieldHorizontalPadding, end = VytaSpacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun PasswordToggleButton(toggle: VytaPasswordToggle, highlighted: Boolean) {
    FieldActionButton(
        VytaFieldAction(
            iconRes = if (toggle.shown) R.drawable.ic_ph_eye_slash else R.drawable.ic_ph_eye,
            description = if (toggle.shown) toggle.hideDescription else toggle.showDescription,
            onClick = toggle.onToggle,
        ),
        highlighted = highlighted,
    )
}

@Composable
private fun FieldActionButton(action: VytaFieldAction, highlighted: Boolean = false) {
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Button)
                .background(if (highlighted) VytaTheme.colors.accentSoft else Color.Transparent)
                .clickable(role = Role.Button, onClick = action.onClick)
                .semantics { contentDescription = action.description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(action.iconRes),
            contentDescription = null,
            tint = if (highlighted) VytaTheme.colors.accentText else VytaTheme.colors.sec,
            modifier = Modifier.size(FieldIconSize),
        )
    }
}

@Composable
private fun FieldMessage(errorText: String?, supportingText: String?) {
    val colors = VytaTheme.colors
    when {
        errorText != null -> {
            Row(
                modifier = Modifier.padding(start = LabelInset).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_warning_circle),
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(MessageIconSize),
                )
                Text(text = errorText, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
        }

        supportingText != null -> {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier = Modifier.padding(start = LabelInset),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun TextFieldPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            VytaTextField(
                value = "demo@example.com",
                onValueChange = {},
                label = "Почта",
                supportingText = "Например, name@example.ru",
                contentType = ContentType.EmailAddress,
            )
            VytaTextField(
                value = "",
                onValueChange = {},
                label = "Пароль",
                placeholder = "Ваш пароль",
                passwordToggle = VytaPasswordToggle(false, "Показать пароль", "Скрыть пароль", {}),
            )
            VytaTextField(
                value = "short",
                onValueChange = {},
                label = "Пароль",
                errorText = "Пароль слишком короткий: нужно минимум 8 символов",
                passwordToggle = VytaPasswordToggle(true, "Показать пароль", "Скрыть пароль", {}),
            )
            VytaTextField(
                value = "Овсяная каша",
                onValueChange = {},
                label = "Название",
                trailingAction = VytaFieldAction(R.drawable.ic_ph_x, "Очистить", {}),
            )
        }
    }
}

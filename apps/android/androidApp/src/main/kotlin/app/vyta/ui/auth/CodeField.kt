package app.vyta.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.auth.AuthValidation
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CellMinHeight = 64.dp
private val CellBorder = 1.dp
private val CellBorderActive = 2.dp
private val CellGap = 8.dp

/**
 * Six boxes over ONE text field: typing, pasting from the clipboard and the system's one-tap SMS/e-mail code
 * suggestion all land in the same field, and the cells only draw it. The ViewModel strips non-digits, so a
 * pasted "Код: 123 456" arrives as six digits.
 *
 * @param readOnly keeps the field focused (and the keyboard up) while a code is being checked; [enabled] is only
 * turned off when no code can be typed at all (dead or locked).
 * @param errorText marks the cells as invalid (error border and a spoken error), e.g. "Неверный код".
 */
@Composable
fun CodeField(
    digits: String,
    onDigitsChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    errorText: String? = null,
    requestFocus: Boolean = true,
) {
    val colors = VytaTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    val description = stringResource(R.string.code_field_description)
    LaunchedEffect(requestFocus, enabled) { if (requestFocus && enabled) focus.requestFocus() }
    BasicTextField(
        value = digits,
        onValueChange = onDigitsChange,
        enabled = enabled,
        readOnly = readOnly,
        singleLine = true,
        interactionSource = interaction,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        cursorBrush = SolidColor(androidx.compose.ui.graphics.Color.Transparent),
        textStyle = MaterialTheme.typography.headlineLarge.copy(color = colors.ink),
        modifier =
            modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .semantics {
                    contentDescription = description
                    contentType = ContentType.SmsOtpCode
                    if (errorText != null) error(errorText)
                },
        decorationBox = {
            // The cells only draw the field: the field itself carries the one spoken description and value.
            Row(
                horizontalArrangement = Arrangement.spacedBy(CellGap),
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            ) {
                repeat(AuthValidation.CODE_LENGTH) { index ->
                    val active =
                        focused && enabled && errorText == null &&
                            index == digits.length.coerceAtMost(AuthValidation.CODE_LENGTH - 1)
                    val border =
                        when {
                            errorText != null -> BorderStroke(CellBorderActive, colors.error)
                            !enabled -> BorderStroke(CellBorder, colors.emptyLine)
                            active -> BorderStroke(CellBorderActive, colors.accent)
                            else -> BorderStroke(CellBorder, colors.line)
                        }
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = CellMinHeight)
                                .background(if (enabled) colors.surf else colors.surf2, VytaShapes.Control)
                                .border(border, VytaShapes.Control),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = digits.getOrNull(index)?.toString().orEmpty(),
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (enabled) colors.ink else colors.sec,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        },
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeFieldPreview() {
    VytaPreviewSurface {
        androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            CodeField(digits = "", onDigitsChange = {}, requestFocus = false)
            CodeField(digits = "1234", onDigitsChange = {}, requestFocus = false)
            CodeField(
                digits = "123456",
                onDigitsChange = {},
                errorText = pluralStringResource(R.plurals.code_attempts_left, 3, 3),
                requestFocus = false,
            )
            CodeField(digits = "123456", onDigitsChange = {}, enabled = false, requestFocus = false)
        }
    }
}

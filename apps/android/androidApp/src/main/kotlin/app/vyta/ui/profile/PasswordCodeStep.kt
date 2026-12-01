package app.vyta.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.account.PASSWORD_CODE_LENGTH
import app.vyta.shared.presentation.profile.ChangePasswordEvent
import app.vyta.shared.presentation.profile.ChangePasswordUiState
import app.vyta.shared.presentation.profile.CodeProblem
import app.vyta.shared.presentation.profile.CodeState
import app.vyta.shared.presentation.profile.PasswordFlow
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CellMinHeight = 64.dp
private val CellBorder = 2.dp
private val BadgeSize = 48.dp
private val BadgeIconSize = 24.dp
private val CaretWidth = 2.dp
private val CaretHeight = 28.dp
private val SmallIconSize = 16.dp

/** The e-mailed code step of both flows (the texts differ: "Подтвердите смену пароля" / "Введите код из письма"). */
@Composable
internal fun PasswordCodeStep(
    state: ChangePasswordUiState,
    onEvent: (ChangePasswordEvent) -> Unit,
    modifier: Modifier,
) {
    val code = state.code
    val forgot = state.flow == PasswordFlow.FORGOT
    val subtitle =
        stringResource(
            if (forgot) R.string.password_code_sub_forgot else R.string.password_code_sub_change,
            state.maskedEmail,
        )
    PasswordStepLayout(
        onBack = { onEvent(ChangePasswordEvent.Back) },
        modifier = modifier,
        content = {
            CodeBadge()
            StepHeader(
                stringResource(
                    if (forgot) R.string.password_code_title_forgot else R.string.password_code_title_change,
                ),
                emphasized(subtitle, state.maskedEmail),
            )
            Column(
                modifier = Modifier.padding(horizontal = VytaSpacing.L).padding(top = VytaSpacing.Xxl),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            ) {
                val wrong = (code.problem as? CodeProblem.WrongCode)?.takeIf { code.stale }
                CodeInput(
                    digits = code.digits,
                    errorText =
                        wrong?.let {
                            pluralStringResource(
                                R.plurals.password_code_wrong,
                                it.attemptsLeft,
                                it.attemptsLeft,
                            )
                        },
                    closed = code.problem == CodeProblem.Dead || code.problem is CodeProblem.Locked,
                    readOnly = code.checking,
                    onChange = { onEvent(ChangePasswordEvent.CodeChanged(it)) },
                )
                CodeMessage(code, state.maskedEmail)
            }
            ResendRow(code, onResend = { onEvent(ChangePasswordEvent.ResendCode) })
        },
        bottom = { CodeCta(code, onEvent) },
    )
}

@Composable
private fun CodeBadge() {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .padding(start = VytaSpacing.Xl, bottom = VytaSpacing.S)
                .size(BadgeSize)
                .clip(CircleShape)
                .background(colors.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_envelope_simple),
            contentDescription = null,
            tint = colors.accentText,
            modifier = Modifier.size(BadgeIconSize),
        )
    }
}

/**
 * Six cells over ONE text field: paste, autofill (SMS/e-mail code) and the keyboard all work on a single value, and
 * a screen reader sees one field, not six. The real text node is invisible; the cells only draw it.
 *
 * While a code is being checked the field is read-only, not disabled, so the keyboard stays up; it is disabled only
 * when entry is [closed] (dead code, server lock). [errorText] marks the field as erroneous for a screen reader.
 */
@Composable
internal fun CodeInput(
    digits: String,
    errorText: String?,
    closed: Boolean,
    readOnly: Boolean,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val focus = remember { FocusRequester() }
    val description = stringResource(R.string.password_code_group)
    val hasError = errorText != null
    LaunchedEffect(closed) { if (!closed) focus.requestFocus() }
    BasicTextField(
        value = digits,
        onValueChange = onChange,
        enabled = !closed,
        readOnly = readOnly,
        singleLine = true,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier =
            modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .semantics {
                    contentDescription = description
                    contentType = ContentType.SmsOtpCode
                    if (errorText != null) error(errorText)
                }.testTag(PasswordTags.CODE_INPUT),
        decorationBox = { inner ->
            Box {
                // The cells only draw; the single field above carries the meaning.
                Row(
                    modifier = Modifier.clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                ) {
                    repeat(PASSWORD_CODE_LENGTH) { index ->
                        CodeCell(
                            char = digits.getOrNull(index),
                            active = !closed && !hasError && index == digits.length,
                            error = hasError,
                            closed = closed,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Box(modifier = Modifier.matchParentSize().alpha(0f)) { inner() }
            }
        },
    )
}

@Composable
private fun CodeCell(
    char: Char?,
    active: Boolean,
    error: Boolean,
    closed: Boolean,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val borderColor =
        when {
            error -> colors.error
            active -> colors.accent
            closed -> colors.emptyLine
            else -> colors.line
        }
    Box(
        modifier =
            modifier
                .heightIn(min = CellMinHeight)
                .clip(VytaShapes.Control)
                .background(if (closed) colors.surf2 else colors.surf)
                .border(BorderStroke(CellBorder, borderColor), VytaShapes.Control),
        contentAlignment = Alignment.Center,
    ) {
        if (char != null) {
            Text(
                text = char.toString(),
                style = MaterialTheme.typography.displaySmall,
                color = if (error) colors.error else colors.ink,
                textAlign = TextAlign.Center,
            )
        } else if (active) {
            Box(Modifier.size(CaretWidth, CaretHeight).background(colors.accent))
        }
    }
}

@Composable
private fun CodeMessage(code: CodeState, maskedEmail: String) {
    val colors = VytaTheme.colors
    when (val problem = code.problem) {
        is CodeProblem.WrongCode -> {
            Row(
                modifier =
                    Modifier
                        .padding(
                            horizontal = VytaSpacing.Xs,
                        ).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_warning_circle),
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(SmallIconSize),
                )
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.password_code_wrong,
                            problem.attemptsLeft,
                            problem.attemptsLeft,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        }

        CodeProblem.Dead -> {
            VytaBanner(
                title = stringResource(R.string.password_code_dead_title),
                text = stringResource(R.string.password_code_dead_body),
                icon = R.drawable.ic_ph_info,
            )
        }

        is CodeProblem.Locked -> {
            VytaBanner(
                title = stringResource(R.string.password_code_locked_title),
                text = stringResource(R.string.password_code_locked_body, formatTime(problem.unlockAt)),
                icon = R.drawable.ic_ph_info,
            )
        }

        CodeProblem.Network -> {
            // The one "Повторить" is the docked button below.
            VytaBanner(
                title = stringResource(R.string.password_code_network_title),
                text = stringResource(R.string.password_code_network_body),
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.Failed -> {
            VytaBanner(
                title = stringResource(R.string.password_code_failed_title),
                text = stringResource(R.string.password_code_failed_body),
                tone = VytaBannerTone.Error,
            )
        }

        null -> {
            val text =
                if (code.justResent) {
                    stringResource(R.string.password_code_resent, maskedEmail)
                } else {
                    stringResource(R.string.password_code_hint)
                }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier =
                    Modifier
                        .padding(
                            horizontal = VytaSpacing.Xs,
                        ).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun ResendRow(code: CodeState, onResend: () -> Unit) {
    val colors = VytaTheme.colors
    Column(modifier = Modifier.padding(horizontal = VytaSpacing.L).padding(top = VytaSpacing.S)) {
        if (code.resendInSeconds == 0 && !code.resending) {
            VytaTextButton(
                text = stringResource(R.string.password_code_resend),
                onClick = onResend,
                inline = true,
                modifier = Modifier.testTag(PasswordTags.RESEND),
            )
        } else {
            Text(
                text = stringResource(R.string.password_code_resend_wait, formatCountdown(code.resendInSeconds)),
                style = MaterialTheme.typography.labelMedium,
                color = colors.sec,
                modifier =
                    Modifier
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = VytaSpacing.Xs),
            )
        }
        Text(
            text = stringResource(R.string.password_code_no_mail),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
            modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
        )
    }
}

@Composable
private fun ColumnScope.CodeCta(code: CodeState, onEvent: (ChangePasswordEvent) -> Unit) {
    val full = code.digits.length == PASSWORD_CODE_LENGTH
    val confirm = stringResource(R.string.password_code_confirm)
    val digitsFirst = stringResource(R.string.password_code_why_digits)
    val problem = code.problem
    when {
        code.checking -> {
            PasswordCta(
                confirm,
                enabled = false,
                why = null,
                busyLabel = stringResource(R.string.password_code_checking),
            ) {}
        }

        problem == CodeProblem.Dead -> {
            PasswordCta(
                label = stringResource(R.string.password_code_new),
                enabled = code.resendInSeconds == 0 && !code.resending,
                why = stringResource(R.string.password_code_resend_wait, formatCountdown(code.resendInSeconds)),
                busyLabel = null,
                onClick = { onEvent(ChangePasswordEvent.ResendCode) },
            )
        }

        problem is CodeProblem.Locked -> {
            val why = stringResource(R.string.password_code_why_locked_until, formatTime(problem.unlockAt))
            PasswordCta(confirm, enabled = false, why = why, busyLabel = null) {}
        }

        problem == CodeProblem.Network -> {
            PasswordCta(
                stringResource(R.string.password_code_retry),
                enabled = full,
                why = digitsFirst,
                busyLabel = null,
                onClick = { onEvent(ChangePasswordEvent.RetryCode) },
            )
        }

        code.stale -> {
            PasswordCta(
                confirm,
                enabled = false,
                why = stringResource(R.string.password_code_why_again),
                busyLabel = null,
            ) {}
        }

        else -> {
            PasswordCta(
                confirm,
                enabled = full,
                why = digitsFirst,
                busyLabel = null,
                onClick = { onEvent(ChangePasswordEvent.RetryCode) },
            )
        }
    }
}

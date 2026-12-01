@file:Suppress("TooManyFunctions")

package app.vyta.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.vyta.R
import app.vyta.shared.auth.AuthValidation
import app.vyta.shared.presentation.auth.CodeProblem
import app.vyta.shared.presentation.auth.CodeState
import app.vyta.shared.presentation.auth.EmailFlowEvent
import app.vyta.shared.presentation.auth.EmailFlowKind
import app.vyta.shared.presentation.auth.EmailFlowStep
import app.vyta.shared.presentation.auth.EmailFlowUiState
import app.vyta.shared.presentation.auth.PasswordBlock
import app.vyta.shared.presentation.auth.PasswordError
import app.vyta.shared.presentation.auth.PasswordState
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaChip
import app.vyta.ui.components.VytaPasswordToggle
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

// --- code step --------------------------------------------------------------------------------------------------

@Composable
internal fun CodeStep(
    state: EmailFlowUiState,
    onEvent: (EmailFlowEvent) -> Unit,
    modifier: Modifier,
) {
    SecureWindowEffect()
    val code = state.code
    val closed = code.problem == CodeProblem.DEAD || code.problem == CodeProblem.LOCKED
    val register = state.kind == EmailFlowKind.REGISTER
    AuthFrame(
        onBack = { onEvent(EmailFlowEvent.Back) },
        modifier = modifier,
        // A locked code has no action to dock: no bar at all instead of an empty strip with a hairline.
        bottomBar = if (code.problem == CodeProblem.LOCKED) null else ({ CodeActions(code, onEvent) }),
    ) {
        AuthHeader(
            title = stringResource(R.string.code_title),
            subtitle =
                stringResource(
                    if (register) R.string.code_subtitle_register else R.string.code_subtitle_reset,
                    state.sentTo,
                ),
            icon = R.drawable.ic_ph_info,
        )
        CodeField(
            digits = code.digits,
            onDigitsChange = { onEvent(EmailFlowEvent.CodeChanged(it)) },
            enabled = !closed,
            readOnly = code.checking || code.resending,
            errorText = wrongCodeText(code),
            modifier = Modifier.testTag(AuthTags.FLOW_CODE),
        )
        CodeStatus(code, state.sentTo)
        CodeProblemBanner(code, onEvent)
        CodeSecondary(code, onEvent)
    }
}

@Composable
private fun wrongCodeText(code: CodeState): String? =
    if (code.problem ==
        CodeProblem.WRONG
    ) {
        pluralStringResource(R.plurals.code_attempts_left, code.attemptsLeft, code.attemptsLeft)
    } else {
        null
    }

@Composable
private fun CodeStatus(code: CodeState, sentTo: String) {
    val colors = VytaTheme.colors
    val text =
        when {
            // The docked button already says «Проверяем…»: once is enough.
            code.checking -> null

            code.problem == CodeProblem.WRONG -> wrongCodeText(code)

            code.resent -> stringResource(R.string.code_resent, sentTo)

            code.problem == CodeProblem.NONE -> stringResource(R.string.code_hint)

            else -> null
        } ?: return
    val isError = code.problem == CodeProblem.WRONG
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) colors.error else colors.sec,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun CodeProblemBanner(code: CodeState, onEvent: (EmailFlowEvent) -> Unit) {
    val modifier = Modifier.fillMaxWidth()
    when (code.problem) {
        CodeProblem.DEAD -> {
            VytaBanner(
                stringResource(R.string.code_dead_body),
                modifier,
                title = stringResource(R.string.code_dead_title),
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.EXPIRED -> {
            VytaBanner(
                stringResource(R.string.code_expired_body),
                modifier,
                title = stringResource(R.string.code_expired_title),
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.LOCKED -> {
            VytaBanner(
                text = stringResource(R.string.code_locked_body, formatClock(code.lockedUntilMillis ?: 0L)),
                modifier = modifier,
                title = stringResource(R.string.code_locked_title),
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.NETWORK -> {
            VytaBanner(
                text = stringResource(R.string.code_network_body),
                modifier = modifier,
                title = stringResource(R.string.auth_network_title),
                action = VytaBannerAction(stringResource(R.string.auth_retry)) { onEvent(EmailFlowEvent.SubmitCode) },
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.RESEND_NETWORK -> {
            VytaBanner(
                text = stringResource(R.string.code_resend_network_body),
                modifier = modifier,
                title = stringResource(R.string.auth_network_title),
                tone = VytaBannerTone.Error,
            )
        }

        CodeProblem.NONE, CodeProblem.WRONG -> {
            Unit
        }
    }
    // A failed request for a new code next to a dead or expired code: the field stays closed, the failure is shown.
    if (code.resendFailed && code.problem != CodeProblem.RESEND_NETWORK) {
        VytaBanner(
            text = stringResource(R.string.code_resend_network_body),
            modifier = modifier,
            title = stringResource(R.string.auth_network_title),
            tone = VytaBannerTone.Error,
        )
    }
}

/** The dock holds only the one action of the moment (and its reason); everything else scrolls with the content. */
@Composable
private fun ColumnScope.CodeActions(code: CodeState, onEvent: (EmailFlowEvent) -> Unit) {
    val needsNewCode = code.problem == CodeProblem.DEAD || code.problem == CodeProblem.EXPIRED
    when {
        code.problem == CodeProblem.LOCKED -> {
            Unit
        }

        code.checking -> {
            VytaPrimaryButton(
                text = stringResource(R.string.code_submit),
                onClick = {},
                busyLabel = stringResource(R.string.code_checking_busy),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        needsNewCode -> {
            VytaPrimaryButton(
                text = resendLabel(code, needsNewCode = true),
                onClick = { onEvent(EmailFlowEvent.Resend) },
                enabled = code.resendSecondsLeft == 0 && !code.resending,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.FLOW_RESEND),
            )
        }

        code.problem == CodeProblem.NETWORK -> {
            VytaPrimaryButton(
                text = stringResource(R.string.auth_retry),
                onClick = { onEvent(EmailFlowEvent.SubmitCode) },
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.FLOW_CODE_RETRY),
            )
        }

        else -> {
            VytaPrimaryButton(
                text = stringResource(R.string.code_submit),
                onClick = { onEvent(EmailFlowEvent.SubmitCode) },
                enabled = code.isFull,
                disabledReason = stringResource(R.string.code_submit_reason),
                showReason = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun resendLabel(code: CodeState, needsNewCode: Boolean): String =
    when {
        code.resendSecondsLeft > 0 -> stringResource(R.string.code_resend_in, formatCountdown(code.resendSecondsLeft))
        needsNewCode -> stringResource(R.string.code_resend_new)
        else -> stringResource(R.string.code_resend)
    }

/** Secondary choices under the field: ask for a new code, check the spam folder, change the address. */
@Composable
private fun CodeSecondary(code: CodeState, onEvent: (EmailFlowEvent) -> Unit) {
    val needsNewCode = code.problem == CodeProblem.DEAD || code.problem == CodeProblem.EXPIRED
    val locked = code.problem == CodeProblem.LOCKED
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        if (!locked && !needsNewCode) {
            VytaTextButton(
                text = resendLabel(code, needsNewCode = false),
                onClick = { onEvent(EmailFlowEvent.Resend) },
                enabled = code.resendSecondsLeft == 0 && !code.resending,
                inline = true,
                modifier = Modifier.testTag(AuthTags.FLOW_RESEND),
            )
            Text(
                text = stringResource(R.string.code_spam_hint),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
        VytaTextButton(
            text = stringResource(R.string.code_change_email),
            onClick = { onEvent(EmailFlowEvent.ChangeEmail) },
            inline = true,
            modifier = Modifier.testTag(AuthTags.FLOW_CHANGE_EMAIL),
        )
    }
}

// --- password step ----------------------------------------------------------------------------------------------

@Composable
internal fun PasswordStep(
    state: EmailFlowUiState,
    onEvent: (EmailFlowEvent) -> Unit,
    modifier: Modifier,
) {
    SecureWindowEffect()
    val form = state.password
    val register = state.kind == EmailFlowKind.REGISTER
    var passwordShown by rememberSaveable { mutableStateOf(false) }
    var repeatShown by rememberSaveable { mutableStateOf(false) }
    val block = form.block
    val submit = { onEvent(EmailFlowEvent.SubmitPassword) }
    AuthFrame(
        onBack = { onEvent(EmailFlowEvent.Back) },
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text =
                    stringResource(
                        if (register) R.string.password_submit_register else R.string.password_submit_reset,
                    ),
                onClick = submit,
                enabled = block == null,
                disabledReason = block?.let { blockReason(it) },
                showReason = true,
                busyLabel = if (form.busy) stringResource(R.string.password_submit_busy) else null,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.FLOW_SUBMIT_PASSWORD),
            )
        },
    ) {
        AuthHeader(
            title = stringResource(if (register) R.string.password_title_register else R.string.password_title_reset),
            subtitle =
                stringResource(
                    if (register) R.string.password_subtitle_register else R.string.password_subtitle_reset,
                ),
        )
        if (state.kind == EmailFlowKind.REGISTER && state.sentTo.isNotEmpty()) {
            VytaChip(stringResource(R.string.password_email_confirmed, state.sentTo))
        } else if (state.kind == EmailFlowKind.RESET) {
            VytaChip(stringResource(R.string.password_code_confirmed))
        }
        PasswordErrorBanner(form.error, onEvent)
        VytaTextField(
            value = form.password,
            onValueChange = { onEvent(EmailFlowEvent.PasswordChanged(it)) },
            label = stringResource(R.string.password_label),
            readOnly = form.busy,
            contentType = ContentType.NewPassword,
            errorText = passwordFieldError(form),
            supportingText = passwordRuleText(form),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            passwordToggle = toggle(passwordShown) { passwordShown = !passwordShown },
            modifier = Modifier.testTag(AuthTags.FLOW_PASSWORD),
        )
        VytaTextField(
            value = form.repeat,
            onValueChange = { onEvent(EmailFlowEvent.RepeatChanged(it)) },
            label = stringResource(R.string.auth_password_repeat_label),
            placeholder = stringResource(R.string.auth_password_repeat_placeholder),
            readOnly = form.busy,
            contentType = ContentType.NewPassword,
            errorText = if (form.mismatch) stringResource(R.string.password_mismatch) else null,
            supportingText = if (block == null) stringResource(R.string.password_match) else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (block == null) submit() }),
            passwordToggle = toggle(repeatShown) { repeatShown = !repeatShown },
            modifier = Modifier.testTag(AuthTags.FLOW_REPEAT),
        )
    }
}

@Composable
private fun toggle(shown: Boolean, onToggle: () -> Unit) =
    VytaPasswordToggle(
        shown = shown,
        showDescription = stringResource(R.string.auth_password_show),
        hideDescription = stringResource(R.string.auth_password_hide),
        onToggle = onToggle,
    )

@Composable
private fun blockReason(block: PasswordBlock): String =
    when (block) {
        PasswordBlock.TOO_SHORT -> stringResource(R.string.password_reason_short)
        PasswordBlock.REPEAT_EMPTY -> stringResource(R.string.password_reason_repeat)
        PasswordBlock.MISMATCH -> stringResource(R.string.password_reason_mismatch)
    }

/** The length hint appears once the user has typed something, so an empty field is not scolded. */
@Composable
private fun passwordFieldError(form: PasswordState): String? =
    when {
        form.error == PasswordError.WEAK -> {
            stringResource(R.string.password_error_weak)
        }

        form.password.isNotEmpty() && form.isTooShort -> {
            stringResource(R.string.password_too_short, form.length, AuthValidation.PASSWORD_MIN - form.length)
        }

        form.length > AuthValidation.PASSWORD_MAX -> {
            stringResource(R.string.password_too_long)
        }

        else -> {
            null
        }
    }

/** The length rule as a row that turns into "подходит" once it holds. */
@Composable
private fun passwordRuleText(form: PasswordState): String =
    if (form.password.length in AuthValidation.PASSWORD_MIN..AuthValidation.PASSWORD_MAX) {
        stringResource(R.string.auth_password_rule_ok)
    } else {
        stringResource(R.string.password_support)
    }

@Composable
private fun PasswordErrorBanner(error: PasswordError?, onEvent: (EmailFlowEvent) -> Unit) {
    val modifier = Modifier.fillMaxWidth()
    when (error) {
        PasswordError.TOKEN_EXPIRED -> {
            VytaBanner(
                text = stringResource(R.string.password_error_expired_body),
                modifier = modifier,
                title = stringResource(R.string.password_error_expired_title),
                action =
                    VytaBannerAction(stringResource(R.string.password_error_expired_action)) {
                        onEvent(EmailFlowEvent.RestartFlow)
                    },
                tone = VytaBannerTone.Error,
            )
        }

        PasswordError.NETWORK -> {
            VytaBanner(
                text = stringResource(R.string.password_error_network_body),
                modifier = modifier,
                title = stringResource(R.string.auth_network_title),
                action =
                    VytaBannerAction(
                        stringResource(R.string.auth_retry),
                    ) { onEvent(EmailFlowEvent.SubmitPassword) },
                tone = VytaBannerTone.Error,
            )
        }

        PasswordError.UNKNOWN -> {
            VytaBanner(
                text = stringResource(R.string.password_error_unknown_body),
                modifier = modifier,
                tone = VytaBannerTone.Error,
            )
        }

        PasswordError.WEAK, null -> {
            Unit
        }
    }
}

// --- previews ---------------------------------------------------------------------------------------------------

private fun codeState(kind: EmailFlowKind, code: CodeState) =
    EmailFlowUiState(kind, step = EmailFlowStep.CODE, code = code, sentTo = "demo@example.com")

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepPreview() {
    VytaTheme {
        EmailFlowScreen(codeState(EmailFlowKind.REGISTER, CodeState(digits = "123", resendSecondsLeft = 45)), {}, {})
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepWrongPreview() {
    val code = CodeState(digits = "111111", problem = CodeProblem.WRONG, attemptsLeft = 3)
    VytaTheme { EmailFlowScreen(codeState(EmailFlowKind.RESET, code), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepDeadPreview() {
    val code = CodeState(digits = "111111", problem = CodeProblem.DEAD, attemptsLeft = 0)
    VytaTheme { EmailFlowScreen(codeState(EmailFlowKind.REGISTER, code), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun CodeStepLockedPreview() {
    val code = CodeState(digits = "111111", problem = CodeProblem.LOCKED, lockedUntilMillis = 1_795_957_200_000L)
    VytaTheme { EmailFlowScreen(codeState(EmailFlowKind.REGISTER, code), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordStepPreview() {
    val state =
        EmailFlowUiState(
            EmailFlowKind.REGISTER,
            step = EmailFlowStep.PASSWORD,
            password = PasswordState(password = "short", repeat = "shor"),
            sentTo = "demo@example.com",
        )
    VytaTheme { EmailFlowScreen(state, {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordLeaveDialogPreview() {
    val state =
        EmailFlowUiState(
            EmailFlowKind.REGISTER,
            step = EmailFlowStep.PASSWORD,
            password = PasswordState(password = "longenough1", repeat = "longenough1"),
            sentTo = "demo@example.com",
            leaveDialog = true,
        )
    VytaTheme { EmailFlowScreen(state, {}, {}) }
}

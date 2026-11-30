@file:Suppress("TooManyFunctions")

package app.vyta.ui.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.vyta.R
import app.vyta.shared.presentation.auth.EmailFlowEvent
import app.vyta.shared.presentation.auth.EmailFlowKind
import app.vyta.shared.presentation.auth.EmailFlowStep
import app.vyta.shared.presentation.auth.EmailFlowUiState
import app.vyta.shared.presentation.auth.InviteError
import app.vyta.shared.presentation.auth.StartBanner
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

/** One screen for the whole e-mail flow (registration or password recovery); the step is part of the state. */
@Composable
fun EmailFlowScreen(
    state: EmailFlowUiState,
    onEvent: (EmailFlowEvent) -> Unit,
    onHaveAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state.step) {
        EmailFlowStep.START -> StartStep(state, onEvent, onHaveAccount, modifier)
        EmailFlowStep.CODE -> CodeStep(state, onEvent, modifier)
        EmailFlowStep.PASSWORD -> PasswordStep(state, onEvent, modifier)
        EmailFlowStep.DONE -> DoneStep(onEvent, modifier)
    }
    if (state.leaveDialog) LeaveDialog(state.kind, onEvent)
}

@Composable
private fun StartStep(
    state: EmailFlowUiState,
    onEvent: (EmailFlowEvent) -> Unit,
    onHaveAccount: () -> Unit,
    modifier: Modifier,
) {
    val form = state.start
    val register = state.kind == EmailFlowKind.REGISTER
    val send = { onEvent(EmailFlowEvent.SubmitStart) }
    AuthFrame(
        onBack = { onEvent(EmailFlowEvent.Back) },
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.register_send_code),
                onClick = send,
                busyLabel = if (form.busy) stringResource(R.string.register_send_code_busy) else null,
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.FLOW_SEND_CODE),
            )
            VytaTextButton(
                text = stringResource(if (register) R.string.register_have_account else R.string.reset_back_to_login),
                onClick = onHaveAccount,
            )
        },
    ) {
        AuthHeader(
            title = stringResource(if (register) R.string.register_title else R.string.reset_title),
            subtitle = stringResource(if (register) R.string.register_subtitle else R.string.reset_subtitle),
        )
        StartBannerView(form.banner, onRetry = send)
        if (register) {
            VytaTextField(
                value = form.invite,
                onValueChange = { onEvent(EmailFlowEvent.InviteChanged(it)) },
                label = stringResource(R.string.invite_label),
                readOnly = form.busy,
                visualTransformation = InviteVisualTransformation,
                errorText = inviteErrorText(form.inviteError),
                supportingText = stringResource(R.string.invite_support),
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Next,
                    ),
                modifier = Modifier.testTag(AuthTags.FLOW_INVITE),
            )
        }
        VytaTextField(
            value = form.email,
            onValueChange = { onEvent(EmailFlowEvent.EmailChanged(it)) },
            label = stringResource(R.string.auth_email_label),
            readOnly = form.busy,
            errorText = emailErrorText(form.emailError),
            supportingText =
                stringResource(
                    if (register) R.string.register_email_support else R.string.reset_email_support,
                ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { send() }),
            contentType = ContentType.EmailAddress,
            modifier = Modifier.testTag(AuthTags.FLOW_EMAIL),
        )
    }
}

@Composable
private fun inviteErrorText(error: InviteError?): String? =
    when (error) {
        InviteError.INCOMPLETE -> stringResource(R.string.invite_error_incomplete)
        InviteError.INVALID -> stringResource(R.string.invite_error_invalid)
        null -> null
    }

@Composable
private fun StartBannerView(banner: StartBanner?, onRetry: () -> Unit) {
    if (banner == null) return
    val body =
        when (banner) {
            StartBanner.Network -> {
                stringResource(R.string.start_banner_network_body)
            }

            StartBanner.Unknown -> {
                stringResource(R.string.start_banner_unknown_body)
            }

            is StartBanner.Cooldown -> {
                banner.seconds?.let { cooldownText(it) } ?: stringResource(R.string.start_banner_cooldown_body_unknown)
            }
        }
    VytaBanner(
        title = stringResource(R.string.start_banner_network_title),
        text = body,
        tone = VytaBannerTone.Error,
        action =
            if (banner is StartBanner.Cooldown) {
                null
            } else {
                VytaBannerAction(
                    stringResource(R.string.auth_retry),
                    onRetry,
                )
            },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Plural minutes, rounded up: the text changes once a minute instead of ticking inside a live region. */
@Composable
private fun cooldownText(seconds: Long): String {
    val minutes = ((seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE).toInt().coerceAtLeast(1)
    return pluralStringResource(R.plurals.start_banner_cooldown_minutes, minutes, minutes)
}

private const val SECONDS_PER_MINUTE = 60L

@Composable
private fun DoneStep(onEvent: (EmailFlowEvent) -> Unit, modifier: Modifier) {
    AuthFrame(
        onBack = null,
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.done_action),
                onClick = { onEvent(EmailFlowEvent.GoToLogin) },
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.FLOW_DONE_LOGIN),
            )
        },
    ) {
        AuthHeader(
            title = stringResource(R.string.done_title),
            subtitle = stringResource(R.string.done_body),
            icon = R.drawable.ic_ph_check_circle,
        )
        VytaBanner(
            text = stringResource(R.string.done_note),
            icon = R.drawable.ic_ph_info,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LeaveDialog(kind: EmailFlowKind, onEvent: (EmailFlowEvent) -> Unit) {
    val register = kind == EmailFlowKind.REGISTER
    VytaConfirmDialog(
        title = stringResource(if (register) R.string.leave_title_register else R.string.leave_title_reset),
        message = stringResource(if (register) R.string.leave_message_register else R.string.leave_message_reset),
        onDismiss = { onEvent(EmailFlowEvent.DismissLeave) },
        primary =
            VytaDialogAction(
                stringResource(if (register) R.string.leave_continue_register else R.string.leave_continue_reset),
            ) { onEvent(EmailFlowEvent.DismissLeave) },
        destructive = VytaDialogAction(stringResource(R.string.leave_confirm)) { onEvent(EmailFlowEvent.ConfirmLeave) },
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RegisterStartPreview() {
    VytaTheme { EmailFlowScreen(EmailFlowUiState(EmailFlowKind.REGISTER), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RegisterStartErrorPreview() {
    val form =
        app.vyta.shared.presentation.auth.StartFormState(
            invite = "ABCD-EF",
            email = "name@mail",
            inviteError = InviteError.INCOMPLETE,
            emailError = app.vyta.shared.presentation.auth.EmailError.INVALID,
            banner = StartBanner.Network,
        )
    VytaTheme { EmailFlowScreen(EmailFlowUiState(EmailFlowKind.REGISTER, start = form), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ResetStartPreview() {
    VytaTheme { EmailFlowScreen(EmailFlowUiState(EmailFlowKind.RESET), {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ResetDonePreview() {
    VytaTheme { EmailFlowScreen(EmailFlowUiState(EmailFlowKind.RESET, step = EmailFlowStep.DONE), {}, {}) }
}

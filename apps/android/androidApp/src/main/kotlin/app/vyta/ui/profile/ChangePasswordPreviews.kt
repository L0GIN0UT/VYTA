package app.vyta.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.presentation.profile.ChangePasswordStep
import app.vyta.shared.presentation.profile.ChangePasswordUiState
import app.vyta.shared.presentation.profile.CodeState
import app.vyta.shared.presentation.profile.FormBanner
import app.vyta.shared.presentation.profile.NewPasswordIssue
import app.vyta.shared.presentation.profile.PasswordFields
import app.vyta.shared.presentation.profile.PasswordFlow
import app.vyta.shared.presentation.profile.SubmitBlocker
import app.vyta.ui.components.VytaConfirmDialogContent
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

// --- Previews -----------------------------------------------------------------------------------------------------

@Suppress("LongParameterList")
internal fun passwordPreviewState(
    step: ChangePasswordStep = ChangePasswordStep.FORM,
    flow: PasswordFlow = PasswordFlow.KNOWN,
    code: CodeState = CodeState(),
    fields: PasswordFields = PasswordFields("Pelikan2026", "Kestrel-2027-lake", "Kestrel-2027-lake"),
    blocker: SubmitBlocker? = null,
    currentWrong: Boolean = false,
    banner: FormBanner? = null,
) = ChangePasswordUiState(
    step = step,
    flow = flow,
    maskedEmail = "a***@mail.ru",
    fields = fields,
    currentWrong = currentWrong,
    blocker = blocker,
    code = code,
    banner = banner,
)

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormReadyPreview() {
    VytaTheme { ChangePasswordScreen(passwordPreviewState(), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormErrorsPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                fields = PasswordFields("wrong", "short", "other"),
                blocker = SubmitBlocker.FIX_CURRENT,
                currentWrong = true,
                banner = FormBanner.NETWORK,
            ).copy(newIssue = NewPasswordIssue.TooShort(5, 5), repeatMismatch = true),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormEmptyPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(fields = PasswordFields(), blocker = SubmitBlocker.ENTER_CURRENT_AND_NEW),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun NewPasswordStepPreview() {
    VytaTheme {
        ChangePasswordScreen(
            passwordPreviewState(
                step = ChangePasswordStep.NEW_PASSWORD,
                flow = PasswordFlow.FORGOT,
                fields = PasswordFields(new = "Kestrel-2027-lake"),
                blocker = SubmitBlocker.REPEAT_NEW,
            ),
            onEvent = {},
        )
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormRateLimitedPreview() {
    VytaTheme { ChangePasswordScreen(passwordPreviewState(banner = FormBanner.RATE_LIMITED), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormFailedPreview() {
    VytaTheme { ChangePasswordScreen(passwordPreviewState(banner = FormBanner.FAILED), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PasswordFormBusyPreview() {
    VytaTheme { ChangePasswordScreen(passwordPreviewState().copy(busy = true), onEvent = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun LeaveDialogPreview() {
    VytaTheme {
        VytaPreviewSurface {
            VytaConfirmDialogContent(
                title = stringResource(R.string.password_leave_title),
                message = stringResource(R.string.password_leave_body),
                primary = VytaDialogAction(stringResource(R.string.password_leave_continue)) {},
                destructive = VytaDialogAction(stringResource(R.string.password_leave_abort)) {},
                cancel = null,
                icon = R.drawable.ic_ph_warning_circle,
            )
        }
    }
}

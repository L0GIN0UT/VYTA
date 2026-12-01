@file:Suppress("TooManyFunctions") // the screen plus one preview per state

package app.vyta.ui.auth

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.vyta.R
import app.vyta.shared.presentation.auth.EmailError
import app.vyta.shared.presentation.auth.LoginEvent
import app.vyta.shared.presentation.auth.LoginFailure
import app.vyta.shared.presentation.auth.LoginUiState
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaPasswordToggle
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoginScreen(
    state: LoginUiState,
    onEvent: (LoginEvent) -> Unit,
    onBack: () -> Unit,
    onForgot: () -> Unit,
    onRegister: () -> Unit,
    modifier: Modifier = Modifier,
    keyboardUp: Boolean = WindowInsets.isImeVisible,
) {
    var passwordShown by rememberSaveable { mutableStateOf(false) }
    val locked = state.lockSecondsLeft > 0
    val largeFont = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    SecureWindowEffect()
    val submit = { onEvent(LoginEvent.Submit) }
    AuthFrame(
        onBack = onBack,
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.login_submit),
                onClick = submit,
                enabled = !locked,
                busyLabel = if (state.busy) stringResource(R.string.login_busy) else null,
                // The lockout banner above already says how long: no second caption in the dock.
                showReason = false,
                disabledReason =
                    if (locked) {
                        // Minute-level on purpose: the spoken state must not change every second.
                        pluralStringResource(
                            R.plurals.login_limited_reason,
                            minutesLeft(state.lockSecondsLeft),
                            minutesLeft(state.lockSecondsLeft),
                        )
                    } else {
                        null
                    },
                modifier = Modifier.fillMaxWidth().testTag(AuthTags.LOGIN_SUBMIT),
            )
            // At large fonts the link would eat a third of the dock: it moves into the scrolling content.
            if (!largeFont && !keyboardUp) {
                VytaTextButton(
                    text = stringResource(R.string.login_no_account),
                    onClick = onRegister,
                    modifier = Modifier.testTag(AuthTags.LOGIN_NO_ACCOUNT),
                )
            }
        },
    ) {
        AuthHeader(title = stringResource(R.string.login_title), subtitle = stringResource(R.string.login_subtitle))
        LoginBanner(state, onRetry = submit)
        VytaTextField(
            value = state.email,
            onValueChange = { onEvent(LoginEvent.EmailChanged(it)) },
            label = stringResource(R.string.auth_email_label),
            placeholder = stringResource(R.string.auth_email_placeholder),
            errorText = emailErrorText(state.emailError),
            readOnly = state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            contentType = ContentType.EmailAddress,
            modifier = Modifier.testTag(AuthTags.LOGIN_EMAIL),
        )
        VytaTextField(
            value = state.password,
            onValueChange = { onEvent(LoginEvent.PasswordChanged(it)) },
            label = stringResource(R.string.login_password_label),
            placeholder = stringResource(R.string.login_password_placeholder),
            errorText =
                when {
                    state.passwordEmpty -> {
                        stringResource(R.string.login_password_error_empty)
                    }

                    state.failure == LoginFailure.INVALID_CREDENTIALS -> {
                        stringResource(
                            R.string.login_error_credentials_inline,
                        )
                    }

                    else -> {
                        null
                    }
                },
            readOnly = state.busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            passwordToggle =
                VytaPasswordToggle(
                    shown = passwordShown,
                    showDescription = stringResource(R.string.auth_password_show),
                    hideDescription = stringResource(R.string.auth_password_hide),
                    onToggle = { passwordShown = !passwordShown },
                ),
            passwordToggleHighlighted = state.showPasswordHint,
            modifier = Modifier.testTag(AuthTags.LOGIN_PASSWORD),
        )
        if (state.showPasswordHint) {
            Text(
                text = stringResource(R.string.login_eye_hint),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
                modifier = Modifier.padding(horizontal = VytaSpacing.Xs).testTag(AuthTags.LOGIN_EYE_HINT),
            )
        }
        VytaTextButton(
            text = stringResource(R.string.login_forgot),
            onClick = onForgot,
            inline = true,
            modifier = Modifier.testTag(AuthTags.LOGIN_FORGOT),
        )
        if (largeFont) {
            VytaTextButton(
                text = stringResource(R.string.login_no_account),
                onClick = onRegister,
                inline = true,
                modifier = Modifier.testTag(AuthTags.LOGIN_NO_ACCOUNT),
            )
        }
    }
}

@Composable
private fun LoginBanner(state: LoginUiState, onRetry: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().testTag(AuthTags.LOGIN_BANNER)
    val retry = VytaBannerAction(stringResource(R.string.auth_retry), onRetry)
    when {
        state.lockSecondsLeft > 0 -> {
            // Calm, not an error: nothing is wrong with the data. The text changes only once a minute; the exact
            // countdown lives in the button's reason.
            VytaBanner(
                title = stringResource(R.string.login_limited_title),
                text = limitedText(state.lockSecondsLeft),
                icon = R.drawable.ic_ph_clock,
                modifier = modifier,
            )
        }

        state.failure == LoginFailure.NETWORK -> {
            VytaBanner(
                title = stringResource(R.string.auth_network_title),
                text = stringResource(R.string.login_network_body),
                action = retry,
                tone = VytaBannerTone.Error,
                modifier = modifier,
            )
        }

        state.failure == LoginFailure.DISABLED -> {
            VytaBanner(
                title = stringResource(R.string.login_error_disabled_title),
                text = stringResource(R.string.login_error_disabled_body),
                tone = VytaBannerTone.Error,
                modifier = modifier,
            )
        }

        state.failure == LoginFailure.UNKNOWN -> {
            VytaBanner(
                title = stringResource(R.string.login_error_unknown_title),
                text = stringResource(R.string.login_error_unknown_body),
                action = retry,
                tone = VytaBannerTone.Error,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun limitedText(seconds: Int): String {
    val minutes = minutesLeft(seconds)
    return pluralStringResource(R.plurals.login_limited_minutes, minutes, minutes)
}

private fun minutesLeft(seconds: Int): Int = ((seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE).coerceAtLeast(1)

private const val SECONDS_PER_MINUTE = 60
private const val LARGE_FONT_SCALE = 1.5f

@Composable
internal fun emailErrorText(error: EmailError?): String? =
    when (error) {
        EmailError.EMPTY -> stringResource(R.string.auth_email_error_empty)
        EmailError.INVALID -> stringResource(R.string.auth_email_error_invalid)
        null -> null
    }

private val filledLogin = LoginUiState(email = "demo@example.com", password = "secret-password")

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun LoginPreview() {
    VytaTheme { LoginScreen(LoginUiState(), {}, {}, {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun LoginLimitedPreview() {
    VytaTheme { LoginScreen(filledLogin.copy(lockSecondsLeft = 899), {}, {}, {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun LoginNetworkErrorPreview() {
    VytaTheme { LoginScreen(filledLogin.copy(failure = LoginFailure.NETWORK), {}, {}, {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun LoginWrongPasswordPreview() {
    VytaTheme {
        LoginScreen(
            filledLogin.copy(failure = LoginFailure.INVALID_CREDENTIALS, invalidAttempts = 2),
            {},
            {},
            {},
            {},
        )
    }
}

@VytaPhonePreviews
@Composable
private fun LoginDisabledPreview() {
    VytaTheme { LoginScreen(filledLogin.copy(failure = LoginFailure.DISABLED), {}, {}, {}, {}) }
}

@VytaPhonePreviews
@Composable
private fun LoginBusyPreview() {
    VytaTheme { LoginScreen(filledLogin.copy(busy = true), {}, {}, {}, {}) }
}

/** The keyboard is up: the dock is the primary button alone, the register link is gone. */
@VytaPhonePreviews
@Composable
private fun LoginKeyboardUpPreview() {
    VytaTheme { LoginScreen(filledLogin, {}, {}, {}, {}, keyboardUp = true) }
}

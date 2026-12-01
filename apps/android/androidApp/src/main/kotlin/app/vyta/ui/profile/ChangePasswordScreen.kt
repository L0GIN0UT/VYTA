package app.vyta.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.profile.ChangePasswordEvent
import app.vyta.shared.presentation.profile.ChangePasswordStep
import app.vyta.shared.presentation.profile.ChangePasswordUiState
import app.vyta.shared.presentation.profile.FormBanner
import app.vyta.shared.presentation.profile.NewPasswordIssue
import app.vyta.shared.presentation.profile.PasswordFields
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.components.VytaPasswordToggle
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val OtherDevicesIconSize = 20.dp
private const val STEP_SLIDE_DIVIDER = 4

/** The standard motion of the app (critically damped), as the finite spec the transitions require. */
private fun <T> stepSpec() =
    spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/** Test handles of the change-password flow. */
object PasswordTags {
    const val SCREEN = "password_screen"
    const val CTA = "password_cta"
    const val FORGOT_LINK = "password_forgot_link"
    const val CODE_INPUT = "password_code_input"
    const val RESEND = "password_code_resend"
}

/** The change-password flow; the step shown comes from the state, the ViewModel owns the transitions. */
@Composable
fun ChangePasswordScreen(
    state: ChangePasswordUiState,
    onEvent: (ChangePasswordEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Always on: with it off the system would close the screen under a running request; the ViewModel decides.
    BackHandler { onEvent(ChangePasswordEvent.Back) }
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = state.step,
        transitionSpec = {
            if (reduceMotion) {
                // "Remove animations": the next step simply appears.
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                // Shared axis X: forward slides in from the end, back from the start.
                val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                val enter =
                    slideInHorizontally(stepSpec<IntOffset>()) { direction * it / STEP_SLIDE_DIVIDER } +
                        fadeIn(stepSpec<Float>())
                val exit =
                    slideOutHorizontally(stepSpec<IntOffset>()) { -direction * it / STEP_SLIDE_DIVIDER } +
                        fadeOut(stepSpec<Float>())
                enter togetherWith exit
            }
        },
        label = "passwordStep",
    ) { step ->
        when (step) {
            ChangePasswordStep.FORM -> PasswordFormStep(state, onEvent, modifier)
            ChangePasswordStep.CODE -> PasswordCodeStep(state, onEvent, modifier)
            ChangePasswordStep.NEW_PASSWORD -> NewPasswordStep(state, onEvent, modifier)
        }
    }
    if (state.leaveDialog) {
        VytaConfirmDialog(
            title = stringResource(R.string.password_leave_title),
            message = stringResource(R.string.password_leave_body),
            onDismiss = { onEvent(ChangePasswordEvent.DismissLeave) },
            icon = R.drawable.ic_ph_warning_circle,
            primary =
                VytaDialogAction(stringResource(R.string.password_leave_continue)) {
                    onEvent(ChangePasswordEvent.DismissLeave)
                },
            destructive =
                VytaDialogAction(stringResource(R.string.password_leave_abort)) {
                    onEvent(ChangePasswordEvent.ConfirmLeave)
                },
        )
    }
}

// --- Step 1: the form ---------------------------------------------------------------------------------------------

@Composable
private fun PasswordFormStep(
    state: ChangePasswordUiState,
    onEvent: (ChangePasswordEvent) -> Unit,
    modifier: Modifier,
) {
    val subtitle = stringResource(R.string.password_form_subtitle, state.maskedEmail)
    PasswordStepLayout(
        onBack = { onEvent(ChangePasswordEvent.Back) },
        modifier = modifier,
        content = {
            StepHeader(stringResource(R.string.password_title), emphasized(subtitle, state.maskedEmail))
            Column(
                modifier = Modifier.padding(horizontal = VytaSpacing.L).padding(top = VytaSpacing.Xxl),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xl),
            ) {
                FormBannerView(state.banner)
                CurrentField(state, onEvent)
                NewAndRepeatFields(
                    state,
                    onEvent,
                    newLabel = R.string.password_new_label,
                    repeatLabel = R.string.password_repeat_label,
                )
                OtherDevicesNote()
            }
        },
        bottom = {
            PasswordCta(
                label = stringResource(R.string.password_send_code),
                enabled = state.blocker == null,
                why = state.blocker?.text(),
                busyLabel = if (state.busy) stringResource(R.string.password_busy_sending) else null,
                onClick = { onEvent(ChangePasswordEvent.Submit) },
            )
        },
    )
}

@Composable
private fun CurrentField(state: ChangePasswordUiState, onEvent: (ChangePasswordEvent) -> Unit) {
    Column {
        VytaTextField(
            value = state.fields.current,
            onValueChange = { onEvent(ChangePasswordEvent.CurrentChanged(it)) },
            label = stringResource(R.string.password_current_label),
            placeholder = stringResource(R.string.password_current_placeholder),
            errorText = if (state.currentWrong) stringResource(R.string.password_current_wrong) else null,
            contentType = ContentType.Password,
            passwordToggle =
                VytaPasswordToggle(
                    shown = state.fields.showCurrent,
                    showDescription = stringResource(R.string.password_show_current),
                    hideDescription = stringResource(R.string.password_hide_current),
                    onToggle = { onEvent(ChangePasswordEvent.ToggleCurrent) },
                ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        VytaTextButton(
            text = stringResource(R.string.password_forgot_link),
            onClick = { onEvent(ChangePasswordEvent.ForgotCurrent) },
            inline = true,
            modifier = Modifier.testTag(PasswordTags.FORGOT_LINK),
        )
    }
}

/** New password with its rule line and the repeat field; used by the form and by the forgot flow. */
@Composable
internal fun NewAndRepeatFields(
    state: ChangePasswordUiState,
    onEvent: (ChangePasswordEvent) -> Unit,
    newLabel: Int,
    repeatLabel: Int,
) {
    val fields: PasswordFields = state.fields
    val issue: NewPasswordIssue? = state.newIssue
    val valid = fields.new.isNotEmpty() && issue == null
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xl)) {
        VytaTextField(
            value = fields.new,
            onValueChange = { onEvent(ChangePasswordEvent.NewChanged(it)) },
            label = stringResource(newLabel),
            placeholder = stringResource(R.string.password_new_placeholder),
            errorText = issue?.text(),
            supportingText =
                if (issue == null) {
                    stringResource(if (valid) R.string.password_rule_ok else R.string.password_rule_hint)
                } else {
                    null
                },
            contentType = ContentType.NewPassword,
            passwordToggle =
                VytaPasswordToggle(
                    shown = fields.showNew,
                    showDescription = stringResource(R.string.password_show_new),
                    hideDescription = stringResource(R.string.password_hide_new),
                    onToggle = { onEvent(ChangePasswordEvent.ToggleNew) },
                ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        VytaTextField(
            value = fields.repeat,
            onValueChange = { onEvent(ChangePasswordEvent.RepeatChanged(it)) },
            label = stringResource(repeatLabel),
            placeholder = stringResource(R.string.password_repeat_placeholder),
            errorText = if (state.repeatMismatch) stringResource(R.string.password_repeat_mismatch) else null,
            contentType = ContentType.NewPassword,
            passwordToggle =
                VytaPasswordToggle(
                    shown = fields.showRepeat,
                    showDescription = stringResource(R.string.password_show_repeat),
                    hideDescription = stringResource(R.string.password_hide_repeat),
                    onToggle = { onEvent(ChangePasswordEvent.ToggleRepeat) },
                ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
    }
}

@Composable
private fun OtherDevicesNote() {
    val colors = VytaTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_info),
            contentDescription = null,
            tint = colors.sec,
            modifier = Modifier.size(OtherDevicesIconSize),
        )
        Text(
            text = stringResource(R.string.password_other_devices),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
    }
}

@Composable
internal fun FormBannerView(banner: FormBanner?) {
    if (banner == null) return
    val (title, body) =
        when (banner) {
            FormBanner.NETWORK -> R.string.password_banner_network_title to R.string.password_banner_network_body
            FormBanner.RATE_LIMITED -> R.string.password_banner_limited_title to R.string.password_banner_limited_body
            FormBanner.FAILED -> R.string.password_banner_failed_title to R.string.password_banner_failed_body
        }
    // The one "Повторить" is the docked button; a second one in the banner would only compete with it.
    VytaBanner(title = stringResource(title), text = stringResource(body), tone = VytaBannerTone.Error)
}

// --- Step 3 (forgot flow): the new password ------------------------------------------------------------------------

@Composable
private fun NewPasswordStep(
    state: ChangePasswordUiState,
    onEvent: (ChangePasswordEvent) -> Unit,
    modifier: Modifier,
) {
    PasswordStepLayout(
        onBack = { onEvent(ChangePasswordEvent.Back) },
        modifier = modifier,
        content = {
            StepHeader(
                stringResource(R.string.password_forgot_title),
                AnnotatedString(stringResource(R.string.password_forgot_sub)),
            )
            Column(
                modifier = Modifier.padding(horizontal = VytaSpacing.L).padding(top = VytaSpacing.Xxl),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xl),
            ) {
                FormBannerView(state.banner)
                NewAndRepeatFields(
                    state,
                    onEvent,
                    newLabel = R.string.password_new_label,
                    repeatLabel = R.string.password_repeat_label_short,
                )
            }
        },
        bottom = {
            PasswordCta(
                label = stringResource(R.string.password_save),
                enabled = state.blocker == null,
                why = state.blocker?.text(),
                busyLabel = if (state.busy) stringResource(R.string.password_busy_saving) else null,
                onClick = { onEvent(ChangePasswordEvent.Submit) },
            )
        },
    )
}

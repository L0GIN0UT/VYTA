package app.vyta.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.SignOutDialog
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaConfirmDialogContent
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.components.VytaDialogSending
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing

/** Everything the shared confirm dialog needs for one [SignOutDialog] variant. */
private data class SignOutSpec(
    val title: String,
    val message: String,
    val primary: VytaDialogAction?,
    val destructive: VytaDialogAction?,
    val cancel: VytaDialogAction?,
    val sending: VytaDialogSending?,
)

@Composable
private fun SignOutDialog.spec(onEvent: (ProfileEvent) -> Unit): SignOutSpec {
    val leave =
        VytaDialogAction(
            stringResource(R.string.signout_without_sending),
        ) { onEvent(ProfileEvent.SignOutWithoutSending) }
    val dismiss = { onEvent(ProfileEvent.DismissSignOut) }
    return when (this) {
        SignOutDialog.Clean -> {
            SignOutSpec(
                title = stringResource(R.string.signout_title),
                message = stringResource(R.string.signout_body_clean),
                primary =
                    VytaDialogAction(
                        stringResource(R.string.signout_confirm),
                    ) { onEvent(ProfileEvent.SignOutWithoutSending) },
                destructive = null,
                cancel = VytaDialogAction(stringResource(R.string.signout_stay), dismiss),
                sending = null,
            )
        }

        is SignOutDialog.CanSend -> {
            SignOutSpec(
                title = stringResource(R.string.signout_title),
                message =
                    if (sendFailed) {
                        stringResource(R.string.signout_body_send_failed)
                    } else {
                        pluralStringResource(R.plurals.signout_body_can_send, unsynced, unsynced)
                    },
                primary =
                    VytaDialogAction(
                        stringResource(R.string.signout_send),
                    ) { onEvent(ProfileEvent.SendAndSignOut) },
                destructive = leave,
                cancel = VytaDialogAction(stringResource(R.string.signout_stay), dismiss),
                sending = null,
            )
        }

        is SignOutDialog.Sending -> {
            SignOutSpec(
                title = stringResource(R.string.signout_title),
                message = pluralStringResource(R.plurals.signout_body_sending, unsynced, unsynced),
                primary = null,
                destructive = leave,
                cancel = VytaDialogAction(stringResource(R.string.signout_stay), dismiss),
                sending = VytaDialogSending(stringResource(R.string.signout_sending)),
            )
        }

        is SignOutDialog.Offline -> {
            SignOutSpec(
                title = stringResource(R.string.signout_title_without_sending),
                message = pluralStringResource(R.plurals.signout_body_offline, unsynced, unsynced),
                primary = VytaDialogAction(stringResource(R.string.signout_stay), dismiss),
                destructive = leave,
                cancel = null,
                sending = null,
            )
        }

        is SignOutDialog.Unsendable -> {
            SignOutSpec(
                title = stringResource(R.string.signout_title_without_sending),
                message = pluralStringResource(R.plurals.signout_body_unsendable, unsynced, unsynced),
                primary = VytaDialogAction(stringResource(R.string.signout_stay), dismiss),
                destructive = leave,
                cancel = null,
                sending = null,
            )
        }
    }
}

@Composable
fun SignOutDialogHost(dialog: SignOutDialog, onEvent: (ProfileEvent) -> Unit) {
    val spec = dialog.spec(onEvent)
    VytaConfirmDialog(
        title = spec.title,
        message = spec.message,
        onDismiss = { onEvent(ProfileEvent.DismissSignOut) },
        primary = spec.primary,
        destructive = spec.destructive,
        cancel = spec.cancel,
        icon = R.drawable.ic_ph_sign_out,
        sending = spec.sending,
    )
}

@Composable
private fun SignOutPreviewItem(dialog: SignOutDialog) {
    val spec = dialog.spec {}
    VytaConfirmDialogContent(
        title = spec.title,
        message = spec.message,
        primary = spec.primary,
        destructive = spec.destructive,
        cancel = spec.cancel,
        icon = R.drawable.ic_ph_sign_out,
        sending = spec.sending,
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun SignOutDialogsPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            SignOutPreviewItem(SignOutDialog.Clean)
            SignOutPreviewItem(SignOutDialog.CanSend(3, sendFailed = false))
            SignOutPreviewItem(SignOutDialog.Sending(3))
            SignOutPreviewItem(SignOutDialog.Offline(3))
            SignOutPreviewItem(SignOutDialog.Unsendable(1))
        }
    }
}

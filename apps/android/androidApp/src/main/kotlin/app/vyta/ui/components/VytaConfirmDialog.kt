package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaSpinAngle

private val DialogMargin = 24.dp
private val DialogBodyPadding = PaddingValues(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 4.dp)
private val DialogFooterPadding = PaddingValues(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 16.dp)
private val BadgeSize = 48.dp
private val BadgeIconSize = 24.dp
private val SpinnerSize = 22.dp

/** One button of a dialog: a label and what it does. */
data class VytaDialogAction(
    val label: String,
    val onClick: () -> Unit,
)

/**
 * The "sending" state of a dialog: the primary action is replaced by a status with a spinner and the destructive
 * action is disabled (with [label] as its spoken reason) until the work ends.
 */
data class VytaDialogSending(
    val label: String,
)

/**
 * Dialog for a decision that is hard to undo (sign out with unsent changes, delete an entry). Layout follows the
 * approved sign-out mockups: a scrollable body (so large fonts never push the buttons off screen) over a fixed
 * footer with full-width stacked actions, at most the window height minus 24 dp margins.
 *
 * - [primary]: the safe, recommended action (accent, 56 dp), for instance "Отправить и выйти".
 * - [destructive]: the irreversible one (outline, error-coloured text, 48 dp); never the filled button.
 * - [cancel]: the quiet way out (text, 48 dp). Scrim, back and [onDismiss] do the same as [cancel].
 * - [secondary]: an in-between choice that is neither the safe default nor irreversible (outline, neutral text),
 *   between [primary] and [destructive].
 * - [body]: extra content under the message (a comparison block, for instance).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VytaConfirmDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    primary: VytaDialogAction? = null,
    destructive: VytaDialogAction? = null,
    cancel: VytaDialogAction? = null,
    @DrawableRes icon: Int? = null,
    sending: VytaDialogSending? = null,
    secondary: VytaDialogAction? = null,
    body: (@Composable () -> Unit)? = null,
) {
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.padding(horizontal = DialogMargin),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        VytaConfirmDialogContent(
            title,
            message,
            primary,
            destructive,
            cancel,
            icon = icon,
            sending = sending,
            secondary = secondary,
            body = body,
        )
    }
}

/** The dialog body without its window, so it can be previewed and screenshot-tested. */
@Composable
fun VytaConfirmDialogContent(
    title: String,
    message: String,
    primary: VytaDialogAction?,
    destructive: VytaDialogAction?,
    cancel: VytaDialogAction?,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    sending: VytaDialogSending? = null,
    secondary: VytaDialogAction? = null,
    body: (@Composable () -> Unit)? = null,
) {
    val colors = VytaTheme.colors
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - DialogMargin * 2)
    val bodyScroll = rememberScrollState()
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(max = maxHeight).semantics { paneTitle = title },
        shape = VytaShapes.CardLarge,
        color = colors.surf,
        contentColor = colors.ink,
    ) {
        Column {
            val bodyModifier =
                Modifier.weight(1f, fill = false).verticalScroll(bodyScroll).padding(DialogBodyPadding)
            Column(
                modifier = bodyModifier,
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            ) {
                if (icon != null) IconBadge(icon)
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
                body?.invoke()
            }
            // A hairline marks the footer when the body continues under it.
            if (bodyScroll.canScrollForward) HorizontalDivider(color = colors.dockLine)
            Column(
                modifier = Modifier.fillMaxWidth().padding(DialogFooterPadding),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                when {
                    sending != null -> SendingStatus(sending.label)
                    primary != null -> VytaPrimaryButton(primary.label, primary.onClick, Modifier.fillMaxWidth())
                }
                if (secondary != null) {
                    VytaOutlineButton(
                        text = secondary.label,
                        onClick = secondary.onClick,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = sending == null,
                        disabledReason = sending?.label,
                    )
                }
                if (destructive != null) {
                    VytaDestructiveButton(
                        text = destructive.label,
                        onClick = destructive.onClick,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = sending == null,
                        disabledReason = sending?.label,
                    )
                }
                if (cancel != null) VytaTextButton(cancel.label, cancel.onClick, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun IconBadge(
    @DrawableRes icon: Int,
) {
    Box(
        modifier = Modifier.size(BadgeSize).clip(VytaShapes.CardLarge).background(VytaTheme.colors.surf2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = VytaTheme.colors.ink,
            modifier = Modifier.size(BadgeIconSize),
        )
    }
}

@Composable
private fun SendingStatus(label: String) {
    val colors = VytaTheme.colors
    val angle = rememberVytaSpinAngle()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Button)
                .background(colors.accent)
                .padding(horizontal = DialogMargin)
                .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_spinner),
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(SpinnerSize).graphicsLayer { rotationZ = angle.value },
        )
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = colors.onAccent)
    }
}

@VytaPreviews
@Composable
private fun ConfirmDialogPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            VytaConfirmDialogContent(
                title = "Выйти из аккаунта?",
                message = "3 изменения ещё не отправлены на сервер. Если выйти сейчас, они пропадут с этого телефона.",
                primary = VytaDialogAction("Отправить и выйти") {},
                destructive = VytaDialogAction("Выйти без отправки") {},
                cancel = VytaDialogAction("Отмена") {},
                icon = R.drawable.ic_ph_sign_out,
            )
            VytaConfirmDialogContent(
                title = "Выйти из аккаунта?",
                message = "Отправляем 3 изменения. Выйдем, когда сервер их примет.",
                primary = null,
                destructive = VytaDialogAction("Выйти без отправки") {},
                cancel = VytaDialogAction("Отмена") {},
                icon = R.drawable.ic_ph_sign_out,
                sending = VytaDialogSending("Отправляем…"),
            )
            VytaConfirmDialogContent(
                title = "Удалить запись?",
                message = "Овсянка на молоке, 250 г исчезнет из завтрака.",
                primary = null,
                destructive = VytaDialogAction("Удалить") {},
                cancel = VytaDialogAction("Отмена") {},
            )
        }
    }
}

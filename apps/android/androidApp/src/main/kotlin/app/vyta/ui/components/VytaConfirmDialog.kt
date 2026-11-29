package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * Confirmation of a destructive or hard-to-undo action (delete an entry, sign out). The confirm button names the
 * action ("Удалить"), never "OK". Both buttons are 48 dp; dismissing by scrim, back or the cancel button is a no-op.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VytaConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BasicAlertDialog(onDismissRequest = onDismiss, modifier = modifier) {
        VytaConfirmDialogContent(title, message, confirmLabel, dismissLabel, onConfirm, onDismiss)
    }
}

/** The dialog body without its window, so it can be previewed and screenshot-tested. */
@Composable
fun VytaConfirmDialogContent(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Surface(modifier = modifier, shape = VytaShapes.CardLarge, color = colors.surf, contentColor = colors.ink) {
        Column(
            modifier = Modifier.padding(VytaSpacing.Xxl),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(text = message, style = MaterialTheme.typography.bodyLarge, color = colors.sec)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = VytaSpacing.S),
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                VytaOutlineButton(text = dismissLabel, onClick = onDismiss, modifier = Modifier.weight(1f))
                VytaPrimaryButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    size = VytaButtonSize.Medium,
                )
            }
        }
    }
}

@VytaPreviews
@Composable
private fun ConfirmDialogPreview() {
    VytaPreviewSurface {
        VytaConfirmDialogContent(
            title = "Удалить запись?",
            message = "Овсянка на молоке, 250 г исчезнет из завтрака.",
            confirmLabel = "Удалить",
            dismissLabel = "Отмена",
            onConfirm = {},
            onDismiss = {},
        )
    }
}

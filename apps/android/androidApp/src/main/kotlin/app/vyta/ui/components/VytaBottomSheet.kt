package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** Scrim opacity of the approved mockups. */
private const val SCRIM_ALPHA = 0.32f

private val HandleWidth = 36.dp
private val HandleHeight = 4.dp

/**
 * Modal bottom sheet in the brand style: surface colour, 28 dp top corners, a small drag handle and a 32% scrim.
 * Dragging down, tapping the scrim and the system back gesture all call [onDismiss]; the caller owns visibility
 * by composing or not composing the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VytaBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = VytaShapes.SheetTop,
        containerColor = VytaTheme.colors.surf,
        contentColor = VytaTheme.colors.ink,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA),
        dragHandle = { VytaSheetHandle() },
        content = { Box(modifier = Modifier.navigationBarsPadding()) { content() } },
    )
}

@Composable
fun VytaSheetHandle(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .padding(vertical = VytaSpacing.M)
                .size(width = HandleWidth, height = HandleHeight)
                .clip(VytaShapes.Chip)
                .background(VytaTheme.colors.emptyLine),
    )
}

/**
 * The visual body of a simple sheet (title, message, one action), laid out inline so it can be previewed and
 * screenshot-tested; [VytaBottomSheet] hosts it at runtime.
 */
@Composable
fun VytaSheetMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Xxl).padding(bottom = VytaSpacing.Xxl),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(text = title, style = MaterialTheme.typography.headlineMedium, color = VytaTheme.colors.ink)
        Text(text = message, style = MaterialTheme.typography.bodyLarge, color = VytaTheme.colors.sec)
        if (action != null) action()
    }
}

@VytaPreviews
@Composable
private fun SheetPreview() {
    VytaPreviewSurface {
        Box(
            modifier = Modifier.fillMaxWidth().background(VytaTheme.colors.surf, VytaShapes.SheetTop),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                VytaSheetHandle()
                VytaSheetMessage(
                    title = "Скоро",
                    message = "Сканер штрихкодов появится в одном из ближайших обновлений.",
                    action = {
                        VytaSecondaryButton(
                            text = "Понятно",
                            onClick = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                )
            }
        }
    }
}

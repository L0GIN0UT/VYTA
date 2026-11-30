package app.vyta.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogWindowProvider
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * The content of a dialog-destination sheet: the dialog window dims by itself, so its dim is switched off and the
 * sheet draws the one scrim of the design. [content] gets `dismiss`, which slides the sheet away before leaving.
 */
@Composable
fun SheetHost(onDismiss: () -> Unit, content: @Composable (dismiss: () -> Unit) -> Unit) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(0f) }
    VytaBottomSheet(onDismiss = onDismiss) { dismiss ->
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) { content { dismiss(null) } }
    }
}

/** Title line of a sheet. */
@Composable
fun SheetTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = VytaTheme.colors.ink,
        modifier = Modifier.semantics { heading() },
    )
}

/** A quiet explanation line. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec, modifier = modifier)
}

/** Options that share a row while they fit and wrap below each other when the font is large. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrappingRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun SpacedRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

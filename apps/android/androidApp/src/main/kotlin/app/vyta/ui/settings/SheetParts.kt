package app.vyta.ui.settings

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogWindowProvider
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaSheetHandle
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * The content of a dialog-destination sheet: the dialog window dims by itself, so its dim is switched off and the
 * sheet draws the one scrim of the design. [content] gets `dismiss`, which slides the sheet away before leaving.
 */
@Composable
fun SheetHost(
    onDismiss: () -> Unit,
    secure: Boolean = false,
    content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.setDimAmount(0f)
        // A sheet that takes a password is its own window: the activity's flag does not cover it.
        if (secure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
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

/**
 * Fill of a card that sits INSIDE a sheet. The sheet is `surf` in light and `surf2` in dark, so the card takes the
 * other of the two, the one that differs from the sheet in either theme (a `surf2` card on the dark sheet vanishes).
 */
@Composable
fun sheetCardColor(): Color = if (VytaTheme.colors.isDark) VytaTheme.colors.surf else VytaTheme.colors.surf2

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

/**
 * A sheet as the screen shows it, for previews and screenshots: dimmed screen, the sheet with its handle and the same
 * inner padding [SheetHost] gives its content. Without it a preview would show the raw content at the screen edges.
 */
@Composable
internal fun SheetPreviewFrame(content: @Composable () -> Unit) {
    // The colours are read INSIDE the theme: outside it they would always be the light ones, also in the dark preview.
    VytaTheme { SheetPreviewBody(content) }
}

@Composable
private fun SheetPreviewBody(content: @Composable () -> Unit) {
    val colors = VytaTheme.colors
    run {
        Box(modifier = Modifier.fillMaxSize().background(colors.bg)) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = PREVIEW_SCRIM_ALPHA)))
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(if (colors.isDark) colors.surf2 else colors.surf, VytaShapes.SheetTop),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VytaSheetHandle(modifier = Modifier.padding(top = VytaSpacing.M))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
                    verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
                    content = { content() },
                )
            }
        }
    }
}

private const val PREVIEW_SCRIM_ALPHA = 0.32f

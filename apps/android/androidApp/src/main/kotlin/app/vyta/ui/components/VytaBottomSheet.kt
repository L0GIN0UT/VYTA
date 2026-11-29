package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.launch

private const val SCRIM_ALPHA = 0.32f
private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val BadgeSize = 48.dp
private val BadgeIconSize = 24.dp
private val SheetPaddingTop = 10.dp
private val SheetPaddingBottom = 20.dp

/**
 * Modal bottom sheet in the brand style: 28 dp top corners, a 32x4 drag handle and a 32% scrim. In the dark theme
 * the sheet is `surf2`: on the near-black screen `surf` would hardly lift off. Dragging down, tapping the scrim
 * and the system back gesture all end in [onDismiss] after the exit animation; [content] gets a `dismiss` that
 * does the same for a button, so the sheet slides away instead of vanishing; it can also run a navigation afterwards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VytaBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (dismiss: (afterwards: (() -> Unit)?) -> Unit) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val colors = VytaTheme.colors
    // Slides the sheet away, then runs [afterwards] (a navigation that replaces the sheet) or, without it, the
    // plain dismissal.
    val dismiss: (afterwards: (() -> Unit)?) -> Unit = { afterwards ->
        // If the user grabs the sheet mid-slide the hide is cancelled: then neither dismiss nor navigate.
        scope.launch { sheetState.hide() }.invokeOnCompletion { cause ->
            if (cause == null) (afterwards ?: onDismiss)()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = sheetState,
        shape = VytaShapes.SheetTop,
        containerColor = if (colors.isDark) colors.surf2 else colors.surf,
        contentColor = colors.ink,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA),
        dragHandle = { VytaSheetHandle(modifier = Modifier.padding(top = SheetPaddingTop)) },
        content = { Box(modifier = Modifier.navigationBarsPadding()) { content(dismiss) } },
    )
}

@Composable
fun VytaSheetHandle(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .size(width = HandleWidth, height = HandleHeight)
                .clip(VytaShapes.Chip)
                .background(VytaTheme.colors.line),
    )
}

/**
 * The visual body of a sheet: an optional round icon badge beside a title and a message, then [content] (actions).
 * Laid out inline so it can be previewed and screenshot-tested; [VytaBottomSheet] hosts it at runtime.
 */
@Composable
fun VytaSheetBody(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    content: @Composable () -> Unit = {},
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M, bottom = SheetPaddingBottom),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.Top,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.size(BadgeSize).clip(VytaShapes.CardLarge).background(colors.surf2),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = colors.sec,
                        modifier = Modifier.size(BadgeIconSize),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(text = message, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
            }
        }
        content()
    }
}

@VytaPreviews
@Composable
private fun SheetPreview() {
    VytaPreviewSurface {
        Column(
            modifier = Modifier.fillMaxWidth().background(VytaTheme.colors.surf, VytaShapes.SheetTop),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VytaSheetHandle(modifier = Modifier.padding(top = SheetPaddingTop))
            VytaSheetBody(
                title = "Скоро",
                message = "Сканер штрихкодов пока в работе.",
                icon = R.drawable.ic_ph_clock,
            ) {
                VytaSecondaryButton(text = "Понятно", onClick = {}, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

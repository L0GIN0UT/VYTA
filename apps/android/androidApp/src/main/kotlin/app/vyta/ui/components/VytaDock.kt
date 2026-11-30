package app.vyta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val SCAN_WEIGHT = 1.5f
private const val NO_SCAN_ICON_FONT_SCALE = 1.5f

/** From this font scale the two-button dock gives way to the single "Добавить" button with a menu. */
const val DOCK_FAB_FONT_SCALE = 1.75f
private val FabShadow = 6.dp
private val FabIconSize = 24.dp
private val FabMinHeight = 56.dp

/** Room a scrolling list leaves at its end so the floating button never covers the last row. */
val AddFabClearance = FabMinHeight + VytaSpacing.L

/**
 * The docked action row of the diary: search and scan (primary, 1.5 times wider). Logging a food is at most three
 * taps from the diary. 52 dp buttons, 8 dp apart, on the screen colour so the list scrolls under it without a
 * hard edge. At very large fonts the scan icon goes first so the label never clips.
 */
@Composable
fun VytaDock(
    onScan: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    scanLabel: String = stringResource(R.string.dock_scan),
    searchLabel: String = stringResource(R.string.dock_search),
    searchDescription: String = stringResource(R.string.dock_search_description),
) {
    val scanIcon = if (LocalDensity.current.fontScale >= NO_SCAN_ICON_FONT_SCALE) null else R.drawable.ic_ph_barcode
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(VytaTheme.colors.bg)
                .reportsBottomObstruction()
                .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        VytaSecondaryButton(
            text = searchLabel,
            onClick = onSearch,
            modifier = Modifier.weight(1f).semantics { contentDescription = searchDescription },
            size = VytaButtonSize.Dock,
            leadingIcon = R.drawable.ic_ph_magnifying_glass,
        )
        VytaPrimaryButton(
            text = scanLabel,
            onClick = onScan,
            modifier = Modifier.weight(SCAN_WEIGHT),
            size = VytaButtonSize.Dock,
            leadingIcon = scanIcon,
        )
    }
}

/**
 * The "Добавить" button of the diary at very large fonts, in place of the dock: it opens a two-item menu (scan,
 * search) over a scrim. [expanded] is hoisted; [onToggle] opens and closes it.
 */
@Composable
fun VytaAddFab(
    expanded: Boolean,
    onToggle: () -> Unit,
    onScan: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val addDescription = stringResource(R.string.dock_add_description)
    val closeLabel = stringResource(R.string.action_close)
    // Back closes the menu first instead of leaving the diary.
    BackHandler(enabled = expanded, onBack = onToggle)
    Box(modifier = modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        // Black in both themes: `ink` turns white in dark, which would brighten the screen.
                        .background(Color.Black.copy(alpha = SCRIM_ALPHA))
                        .clickable(onClickLabel = closeLabel, onClick = onToggle),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(VytaSpacing.Screen).reportsBottomObstruction(),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            if (expanded) {
                VytaPrimaryButton(
                    text = stringResource(R.string.dock_scan),
                    onClick = onScan,
                    modifier = Modifier.fillMaxWidth(),
                    size = VytaButtonSize.Dock,
                    leadingIcon = null,
                )
                VytaSecondaryButton(
                    text = stringResource(R.string.dock_search),
                    onClick = onSearch,
                    modifier = Modifier.fillMaxWidth(),
                    size = VytaButtonSize.Dock,
                    leadingIcon = null,
                )
            }
            Row(
                modifier =
                    Modifier
                        .shadow(FabShadow, VytaShapes.Control)
                        .clip(VytaShapes.Control)
                        .background(colors.accent)
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { contentDescription = if (expanded) closeLabel else addDescription }
                        .heightIn(min = FabMinHeight)
                        .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S),
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(if (expanded) R.drawable.ic_ph_x else R.drawable.ic_ph_plus),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(FabIconSize),
                )
                Text(
                    text = if (expanded) closeLabel else stringResource(R.string.dock_add),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onAccent,
                )
            }
        }
    }
}

private const val SCRIM_ALPHA = 0.5f

@VytaPreviews
@Composable
private fun DockPreview() {
    VytaPreviewSurface { VytaDock(onScan = {}, onSearch = {}) }
}

// The preview surface adds 20 dp of padding on each side, so these widths are the real window widths.
@Preview(name = "320 dp, font 200%", widthDp = 320, fontScale = 2f)
@Preview(name = "360 dp, font 130%", widthDp = 360, fontScale = 1.3f)
@Preview(name = "390 dp, font 150%", widthDp = 390, fontScale = 1.5f)
@Preview(name = "320 dp", widthDp = 320)
@Composable
private fun DockNarrowPreview() {
    VytaPreviewSurface { VytaDock(onScan = {}, onSearch = {}) }
}

@Preview(name = "FAB closed, font 200%", widthDp = 390, heightDp = 400, fontScale = 2f)
@Composable
private fun FabClosedPreview() {
    VytaPreviewSurface { VytaAddFab(expanded = false, onToggle = {}, onScan = {}, onSearch = {}) }
}

@Preview(name = "FAB open, font 200%", widthDp = 390, heightDp = 400, fontScale = 2f)
@Preview(
    name = "FAB open, font 200% dark",
    widthDp = 390,
    heightDp = 400,
    fontScale = 2f,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun FabOpenPreview() {
    VytaPreviewSurface { VytaAddFab(expanded = true, onToggle = {}, onScan = {}, onSearch = {}) }
}

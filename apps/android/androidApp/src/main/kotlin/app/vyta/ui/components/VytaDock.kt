package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val SCAN_WEIGHT = 1.4f
private const val COMPACT_FONT_SCALE = 1.3f
private const val NO_SCAN_ICON_FONT_SCALE = 1.5f
private val CompactSecondarySize = 56.dp
private val CompactSecondaryWidth = 96.dp

/**
 * The docked action row of the diary: scan (primary), photo and search. Logging a food is at most three taps
 * from the diary, and the scan action is the most prominent. 52 dp buttons, 8 dp apart, on the screen colour so
 * the list scrolls under it without a hard edge.
 *
 * When a secondary button would be narrower than [CompactSecondaryWidth] (small phones) or the font is scaled up
 * to 130 % and more, photo and search show their icon only, with a spoken name, instead of a clipped label.
 */
@Composable
fun VytaDock(
    onScan: () -> Unit,
    onPhoto: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    scanLabel: String = stringResource(R.string.dock_scan),
    photoLabel: String = stringResource(R.string.dock_photo),
    searchLabel: String = stringResource(R.string.dock_search),
    photoDescription: String = stringResource(R.string.dock_photo_description),
    searchDescription: String = stringResource(R.string.dock_search_description),
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().background(VytaTheme.colors.bg).reportsBottomObstruction()) {
        val gaps = VytaSpacing.S * 2
        val rowWidth = maxWidth - VytaSpacing.Screen * 2 - gaps
        val secondaryWidth = rowWidth / (SCAN_WEIGHT + 2f)
        val fontScale = LocalDensity.current.fontScale
        val compact = secondaryWidth < CompactSecondaryWidth || fontScale >= COMPACT_FONT_SCALE
        // At very large fonts even "Сканировать" alone barely fits: its icon goes, the label stays.
        val scanIcon = if (fontScale >= NO_SCAN_ICON_FONT_SCALE) null else R.drawable.ic_ph_barcode
        // Compact: the two secondary buttons are fixed icon squares and scan takes all the rest of the row.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            VytaPrimaryButton(
                text = scanLabel,
                onClick = onScan,
                modifier = Modifier.weight(if (compact) 1f else SCAN_WEIGHT),
                size = VytaButtonSize.Dock,
                leadingIcon = scanIcon,
            )
            VytaSecondaryButton(
                text = photoLabel,
                onClick = onPhoto,
                modifier = if (compact) Modifier.width(CompactSecondarySize) else Modifier.weight(1f),
                size = VytaButtonSize.Dock,
                leadingIcon = R.drawable.ic_ph_camera,
                iconOnlyDescription = if (compact) photoDescription else null,
            )
            VytaSecondaryButton(
                text = searchLabel,
                onClick = onSearch,
                modifier = if (compact) Modifier.width(CompactSecondarySize) else Modifier.weight(1f),
                size = VytaButtonSize.Dock,
                leadingIcon = R.drawable.ic_ph_magnifying_glass,
                iconOnlyDescription = if (compact) searchDescription else null,
            )
        }
    }
}

@VytaPreviews
@Composable
private fun DockPreview() {
    VytaPreviewSurface { VytaDock(onScan = {}, onPhoto = {}, onSearch = {}) }
}

// The preview surface adds 20 dp of padding on each side, so these widths are the real window widths.
@Preview(name = "320 dp, font 200%", widthDp = 320, fontScale = 2f)
@Preview(name = "360 dp, font 130%", widthDp = 360, fontScale = 1.3f)
@Preview(name = "390 dp, font 150%", widthDp = 390, fontScale = 1.5f)
@Preview(name = "320 dp", widthDp = 320)
@Composable
private fun DockNarrowPreview() {
    VytaPreviewSurface { VytaDock(onScan = {}, onPhoto = {}, onSearch = {}) }
}

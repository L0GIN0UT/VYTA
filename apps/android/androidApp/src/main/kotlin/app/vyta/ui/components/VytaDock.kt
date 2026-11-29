package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val SCAN_WEIGHT = 1.4f

/**
 * The docked action row of the diary: scan (primary), photo and search. Logging a food is at most three taps
 * from the diary, and the scan action is the most prominent. 52 dp buttons, 8 dp apart, on the screen colour so
 * the list scrolls under it without a hard edge.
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
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(VytaTheme.colors.bg)
                .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        VytaPrimaryButton(
            text = scanLabel,
            onClick = onScan,
            modifier = Modifier.weight(SCAN_WEIGHT),
            size = VytaButtonSize.Dock,
            leadingIcon = R.drawable.ic_ph_barcode,
        )
        VytaSecondaryButton(
            text = photoLabel,
            onClick = onPhoto,
            modifier = Modifier.weight(1f),
            size = VytaButtonSize.Dock,
            leadingIcon = R.drawable.ic_ph_camera,
        )
        VytaSecondaryButton(
            text = searchLabel,
            onClick = onSearch,
            modifier = Modifier.weight(1f),
            size = VytaButtonSize.Dock,
            leadingIcon = R.drawable.ic_ph_magnifying_glass,
        )
    }
}

@VytaPreviews
@Composable
private fun DockPreview() {
    VytaPreviewSurface { VytaDock(onScan = {}, onPhoto = {}, onSearch = {}) }
}

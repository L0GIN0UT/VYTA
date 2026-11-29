package app.vyta.ui.nav

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import app.vyta.R
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaSheetBody
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

@StringRes
private fun ComingSoonFeature.messageRes(): Int =
    when (this) {
        ComingSoonFeature.SCANNER -> R.string.coming_soon_scanner
        ComingSoonFeature.PHOTO -> R.string.coming_soon_photo
        ComingSoonFeature.WEIGHT -> R.string.coming_soon_weight
        ComingSoonFeature.PROGRESS -> R.string.coming_soon_progress
        ComingSoonFeature.ADMIN -> R.string.coming_soon_admin
    }

/**
 * Entry points that exist before their feature (scanner, photo, weight, admin) open this sheet instead of
 * doing nothing, so the UI is complete and honest about what is missing. For the food-logging features the sheet
 * offers what works today: search and manual entry for the slot and day the user came from.
 */
fun NavGraphBuilder.comingSoonDestination(navigator: VytaNavigator) {
    // The dialog window itself is empty; the sheet draws its own scrim and surface above the previous screen.
    dialog<ComingSoonRoute>(dialogProperties = DialogProperties(usePlatformDefaultWidth = false)) { entry ->
        val route = entry.toRoute<ComingSoonRoute>()
        val target = route.date?.let { date -> route.slotKey?.let { LocalDate.parse(date) to it } }
        ComingSoonSheet(
            feature = route.feature,
            canLogManually = target != null,
            onDismiss = navigator::back,
            onSearch = { if (target != null) navigator.openSearchReplacingSheet(target.first, target.second) },
            onManual = { if (target != null) navigator.openManualFoodReplacingSheet(target.first, target.second) },
        )
    }
}

@Composable
fun ComingSoonSheet(
    feature: ComingSoonFeature,
    canLogManually: Boolean,
    onDismiss: () -> Unit,
    onSearch: () -> Unit,
    onManual: () -> Unit,
) {
    // The dialog window dims the screen by itself; the sheet draws the one scrim of the design, so this one goes.
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(0f) }
    VytaBottomSheet(onDismiss = onDismiss) { dismiss ->
        // Each action slides the sheet away first and only then navigates (search and manual entry replace it).
        ComingSoonContent(
            feature,
            canLogManually,
            onDismiss = { dismiss(null) },
            onSearch = { dismiss(onSearch) },
            onManual = { dismiss(onManual) },
        )
    }
}

/** The sheet body without its window (previews, screenshots). */
@Composable
fun ComingSoonContent(
    feature: ComingSoonFeature,
    canLogManually: Boolean,
    onDismiss: () -> Unit,
    onSearch: () -> Unit,
    onManual: () -> Unit,
) {
    VytaSheetBody(
        title = stringResource(R.string.coming_soon_title),
        message = stringResource(feature.messageRes()),
        icon = R.drawable.ic_ph_clock,
    ) {
        if (canLogManually) {
            Text(
                text = stringResource(R.string.coming_soon_meanwhile),
                style = MaterialTheme.typography.labelMedium,
                color = VytaTheme.colors.sec,
                modifier = Modifier.padding(start = VytaSpacing.Xs),
            )
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                VytaPrimaryButton(
                    text = stringResource(R.string.coming_soon_search),
                    onClick = onSearch,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = R.drawable.ic_ph_magnifying_glass,
                )
                VytaOutlineButton(
                    text = stringResource(R.string.coming_soon_manual),
                    onClick = onManual,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = R.drawable.ic_ph_pencil_simple,
                )
            }
            VytaTextButton(
                text = stringResource(R.string.action_ok),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            VytaSecondaryButton(
                text = stringResource(R.string.action_ok),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun ComingSoonPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            ComingSoonContent(
                ComingSoonFeature.SCANNER,
                canLogManually = true,
                onDismiss = {},
                onSearch = {},
                onManual = {},
            )
            ComingSoonContent(
                ComingSoonFeature.WEIGHT,
                canLogManually = false,
                onDismiss = {},
                onSearch = {},
                onManual = {},
            )
        }
    }
}

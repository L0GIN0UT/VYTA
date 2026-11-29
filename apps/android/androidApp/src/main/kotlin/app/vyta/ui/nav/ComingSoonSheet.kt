package app.vyta.ui.nav

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import app.vyta.R
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaSheetMessage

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
 * doing nothing, so the UI is complete and honest about what is missing.
 */
fun NavGraphBuilder.comingSoonDestination(navigator: VytaNavigator) {
    // The dialog window itself is empty; the sheet draws its own scrim and surface above the previous screen.
    dialog<ComingSoonRoute>(dialogProperties = DialogProperties(usePlatformDefaultWidth = false)) { entry ->
        ComingSoonSheet(feature = entry.toRoute<ComingSoonRoute>().feature, onDismiss = navigator::back)
    }
}

@Composable
fun ComingSoonSheet(feature: ComingSoonFeature, onDismiss: () -> Unit) {
    VytaBottomSheet(onDismiss = onDismiss) {
        VytaSheetMessage(
            title = stringResource(R.string.coming_soon_title),
            message = stringResource(feature.messageRes()),
            action = {
                VytaSecondaryButton(
                    text = stringResource(R.string.action_ok),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
}

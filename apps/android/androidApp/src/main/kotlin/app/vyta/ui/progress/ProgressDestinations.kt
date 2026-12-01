package app.vyta.ui.progress

import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.ProgressRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.TabRoot
import app.vyta.ui.nav.VytaNavigator

/** The progress tab: weight and calorie charts arrive in their own slice, until then a "soon" screen. */
@Suppress("UnusedParameter")
fun NavGraphBuilder.progressDestinations(navigator: VytaNavigator) {
    composable<ProgressRoute> {
        TabRoot { StubScreen(title = stringResource(R.string.progress_stub_title), onBack = null) }
    }
}

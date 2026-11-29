package app.vyta.ui.profile

import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.ProfileRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.VytaNavigator

/** The profile tab. Placeholder until the profile slice. */
@Suppress("UnusedParameter")
fun NavGraphBuilder.profileDestinations(navigator: VytaNavigator) {
    composable<ProfileRoute> { StubScreen(title = stringResource(R.string.profile_stub_title), onBack = null) }
}

package app.vyta.ui.auth

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.LoginRoute
import app.vyta.ui.nav.RegisterRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.WelcomeRoute

/** Welcome, register and login. Placeholders until the auth slice. */
fun NavGraphBuilder.authDestinations(navigator: VytaNavigator) {
    composable<WelcomeRoute> { AuthStub(onBack = null) }
    composable<RegisterRoute> { AuthStub(onBack = navigator::back) }
    composable<LoginRoute> { AuthStub(onBack = navigator::back) }
}

@Composable
private fun AuthStub(onBack: (() -> Unit)?) {
    StubScreen(title = stringResource(R.string.auth_stub_title), onBack = onBack)
}

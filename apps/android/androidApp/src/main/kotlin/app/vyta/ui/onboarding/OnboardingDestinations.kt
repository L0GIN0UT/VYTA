package app.vyta.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.AboutRoute
import app.vyta.ui.nav.ActivityRoute
import app.vyta.ui.nav.GoalRoute
import app.vyta.ui.nav.PlanResultRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.VytaNavigator

/** About, activity, goal and plan-result steps (first run and goal editing). Placeholders until that slice. */
fun NavGraphBuilder.onboardingDestinations(navigator: VytaNavigator) {
    composable<AboutRoute> { OnboardingStub(onBack = null) }
    composable<ActivityRoute> { OnboardingStub(onBack = navigator::back) }
    composable<GoalRoute> { OnboardingStub(onBack = navigator::back) }
    composable<PlanResultRoute> { OnboardingStub(onBack = navigator::back) }
}

@Composable
private fun OnboardingStub(onBack: (() -> Unit)?) {
    StubScreen(title = stringResource(R.string.onboarding_stub_title), onBack = onBack)
}

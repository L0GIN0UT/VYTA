package app.vyta.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.shared.presentation.onboarding.OnboardingStep
import app.vyta.shared.presentation.onboarding.OnboardingUiState
import app.vyta.shared.presentation.onboarding.OnboardingViewModel
import app.vyta.ui.auth.CollectEffects
import app.vyta.ui.nav.AboutRoute
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * The three steps (about you, activity, goal) and the plan are ONE destination: the draft lives in one ViewModel and
 * one back handler walks the steps. The root graph switches by itself once the first plan is saved. The routes of the
 * later steps in `Routes.kt` stay unused.
 */
fun NavGraphBuilder.onboardingDestinations() {
    composable<AboutRoute> { OnboardingHost() }
}

@Composable
private fun OnboardingHost() {
    val viewModel: OnboardingViewModel = koinViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The first step has nowhere to go back to: the system back leaves the app as usual.
    BackHandler(enabled = state.step != OnboardingStep.ABOUT) { viewModel.onEvent(OnboardingEvent.Back) }
    OnboardingSteps(state, viewModel::onEvent)
}

@Composable
internal fun OnboardingSteps(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Crossfade, not a slide: "Remove animations" turns it into an instant switch.
    Crossfade(targetState = state.step, modifier = modifier, label = "onboarding-step") { step ->
        when (step) {
            OnboardingStep.ABOUT -> AboutScreen(state, onEvent)
            OnboardingStep.ACTIVITY -> ActivityScreen(state, onEvent)
            OnboardingStep.GOAL -> GoalScreen(state, onEvent)
            OnboardingStep.RESULT -> PlanResultScreen(state, onEvent)
        }
    }
}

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
import app.vyta.shared.presentation.onboarding.OnboardingEffect
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.shared.presentation.onboarding.OnboardingFlowMode
import app.vyta.shared.presentation.onboarding.OnboardingStep
import app.vyta.shared.presentation.onboarding.OnboardingUiState
import app.vyta.shared.presentation.onboarding.OnboardingViewModel
import app.vyta.ui.auth.CollectEffects
import app.vyta.ui.nav.AboutRoute
import app.vyta.ui.nav.OnboardingMode
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * The four steps (about you, activity, goal, plan) are ONE destination: the draft lives in one ViewModel and one
 * back handler walks the steps. First run and goal editing share it; the root graph switches by itself after the
 * first plan is saved, while editing closes the screen through [OnboardingEffect.Close]. The routes of the later
 * steps in `Routes.kt` stay unused.
 */
fun NavGraphBuilder.onboardingDestinations(navigator: VytaNavigator) {
    composable<AboutRoute> {
        val mode = remember { navigator.onboardingMode().toFlowMode() }
        OnboardingHost(mode = mode, onClose = navigator::back)
    }
}

@Composable
private fun OnboardingHost(mode: OnboardingFlowMode, onClose: () -> Unit) {
    val viewModel: OnboardingViewModel = koinViewModel { parametersOf(mode) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            OnboardingEffect.Close -> onClose()
        }
    }
    // The first step of the first run has nowhere to go back to: the system back leaves the app as usual.
    BackHandler(enabled = state.step != OnboardingStep.ABOUT) { viewModel.onEvent(OnboardingEvent.Back) }
    if (state.loading) {
        // The stored plan is being read for the editor: nothing to show yet, and nothing the user could edit.
        Box(modifier = Modifier.fillMaxSize().background(VytaTheme.colors.bg))
    } else {
        OnboardingSteps(state, viewModel::onEvent)
    }
}

private fun OnboardingMode.toFlowMode(): OnboardingFlowMode =
    when (this) {
        OnboardingMode.FIRST_RUN -> OnboardingFlowMode.FIRST_RUN
        OnboardingMode.EDIT_GOAL -> OnboardingFlowMode.EDIT_GOAL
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
            OnboardingStep.UNDER18 -> Under18Screen(onEvent)
            OnboardingStep.ACTIVITY -> ActivityScreen(state, onEvent)
            OnboardingStep.GOAL -> GoalScreen(state, onEvent)
            OnboardingStep.RESULT -> PlanResultScreen(state, onEvent)
        }
    }
}

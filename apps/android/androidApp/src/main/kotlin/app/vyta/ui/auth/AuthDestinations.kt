package app.vyta.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.shared.presentation.auth.EmailFlowEffect
import app.vyta.shared.presentation.auth.EmailFlowEvent
import app.vyta.shared.presentation.auth.EmailFlowKind
import app.vyta.shared.presentation.auth.EmailFlowViewModel
import app.vyta.shared.presentation.auth.LoginEvent
import app.vyta.shared.presentation.auth.LoginViewModel
import app.vyta.ui.nav.LoginRoute
import app.vyta.ui.nav.RegisterRoute
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.WelcomeRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Welcome, register and login. Each multi-step flow lives inside ONE destination (its steps are ViewModel state):
 * registration in [RegisterRoute], password recovery inside [LoginRoute] ("Забыли пароль?"). Success of a sign-in
 * or registration needs no navigation: the session switches the root graph.
 */
fun NavGraphBuilder.authDestinations(navigator: VytaNavigator) {
    composable<WelcomeRoute> {
        WelcomeScreen(onHaveInvite = navigator::openRegister, onLogin = navigator::openLogin)
    }
    composable<RegisterRoute> {
        EmailFlowHost(
            kind = EmailFlowKind.REGISTER,
            onClose = navigator::back,
            onHaveAccount = navigator::openLogin,
            onToLogin = {},
        )
    }
    composable<LoginRoute> { LoginHost(navigator) }
}

@Composable
private fun LoginHost(navigator: VytaNavigator) {
    val login: LoginViewModel = koinViewModel()
    val state by login.state.collectAsStateWithLifecycle()
    var recovering by rememberSaveable { mutableStateOf(false) }
    // A new recovery attempt gets a new ViewModel, so a finished one never shows its "done" step again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    if (recovering) {
        EmailFlowHost(
            kind = EmailFlowKind.RESET,
            viewModelKey = "reset-$attempt",
            onClose = { recovering = false },
            onHaveAccount = { recovering = false },
            onToLogin = { email ->
                login.onEvent(LoginEvent.EmailChanged(email))
                recovering = false
            },
        )
    } else {
        LoginScreen(
            state = state,
            onEvent = login::onEvent,
            onBack = navigator::back,
            onForgot = {
                attempt++
                recovering = true
            },
            onRegister = navigator::openRegister,
        )
    }
}

@Composable
private fun EmailFlowHost(
    kind: EmailFlowKind,
    onClose: () -> Unit,
    onHaveAccount: () -> Unit,
    onToLogin: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModelKey: String? = null,
) {
    val viewModel: EmailFlowViewModel = koinViewModel(key = viewModelKey) { parametersOf(kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                EmailFlowEffect.Close -> onClose()
                is EmailFlowEffect.ToLogin -> onToLogin(effect.email)
            }
        }
    }
    BackHandler { viewModel.onEvent(EmailFlowEvent.Back) }
    EmailFlowScreen(state = state, onEvent = viewModel::onEvent, onHaveAccount = onHaveAccount, modifier = modifier)
}

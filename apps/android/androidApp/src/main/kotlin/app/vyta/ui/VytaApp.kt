package app.vyta.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.ui.auth.authDestinations
import app.vyta.ui.diary.diaryDestinations
import app.vyta.ui.food.foodDestinations
import app.vyta.ui.messages.UserMessageEffect
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.AboutRoute
import app.vyta.ui.nav.AuthGraph
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.LoginRoute
import app.vyta.ui.nav.MainGraph
import app.vyta.ui.nav.MainTab
import app.vyta.ui.nav.OnboardingGraph
import app.vyta.ui.nav.OnboardingMode
import app.vyta.ui.nav.VytaBottomBar
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.WelcomeRoute
import app.vyta.ui.nav.comingSoonDestination
import app.vyta.ui.onboarding.onboardingDestinations
import app.vyta.ui.profile.profileDestinations
import app.vyta.ui.progress.progressDestinations
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.flow.Flow

/**
 * The whole UI below the theme. [destination] (from AppStartViewModel) decides which root graph is shown;
 * nothing is composed while it is [AppDestination.Loading] (the system splash is still up).
 */
@Composable
fun VytaApp(
    destination: AppDestination,
    userMessages: Flow<UserMessage>,
    modifier: Modifier = Modifier,
    // Hoisted so a test can drive navigation; production always uses the default.
    navController: NavHostController = rememberNavController(),
) {
    if (destination == AppDestination.Loading) {
        Box(modifier = modifier.fillMaxSize().background(VytaTheme.colors.bg))
    } else {
        VytaAppContent(destination, userMessages, navController, modifier)
    }
}

@Composable
private fun VytaAppContent(
    destination: AppDestination,
    userMessages: Flow<UserMessage>,
    navController: NavHostController,
    modifier: Modifier,
) {
    val navigator = remember(navController) { VytaNavigator(navController) }
    val snackbarState = remember { SnackbarHostState() }
    // The graph first shown is the one that was resolved when the NavHost was created; later changes navigate.
    val startGraph = remember { destination.startGraph() }
    UserMessageEffect(userMessages, snackbarState)
    RootGraphEffect(navController, destination)

    val currentEntry by navController.currentBackStackEntryAsState()
    val selectedTab =
        currentEntry?.destination?.let { current -> MainTab.entries.firstOrNull { current.hasRoute(it.route::class) } }

    Scaffold(
        modifier = modifier,
        containerColor = VytaTheme.colors.bg,
        // Screens apply their own insets; the bottom bar handles the navigation-bar inset itself.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { VytaSnackbarHost(snackbarState) },
        bottomBar = {
            if (selectedTab != null) {
                VytaBottomBar(selected = selectedTab, onSelect = { navController.openTab(it) })
            }
        },
    ) { padding ->
        VytaNavHost(navController, navigator, startGraph, Modifier.padding(padding))
    }
}

@Composable
internal fun VytaNavHost(
    navController: NavHostController,
    navigator: VytaNavigator,
    startGraph: Any,
    modifier: Modifier,
) {
    NavHost(navController = navController, startDestination = startGraph, modifier = modifier) {
        navigation<AuthGraph>(startDestination = WelcomeRoute) {
            authDestinations(navigator)
        }
        navigation<OnboardingGraph>(startDestination = AboutRoute) {
            onboardingDestinations(navigator)
        }
        navigation<MainGraph>(startDestination = DiaryRoute) {
            diaryDestinations(navigator)
            foodDestinations(navigator)
            progressDestinations(navigator)
            profileDestinations(navigator)
            comingSoonDestination(navigator)
        }
    }
}

/** Switches the root graph when the derived destination changes; the back stack of the old graph is dropped. */
@Composable
private fun RootGraphEffect(navController: NavController, destination: AppDestination) {
    LaunchedEffect(destination) {
        val target = destination.startGraph()
        val current = navController.currentDestination
        val alreadyThere = current?.hierarchy?.any { it.hasRoute(target::class) } == true
        // Editing the goal pushes the onboarding graph over Main: not a reason to leave Main.
        val editingGoalOverMain = destination == AppDestination.Main && navController.isEditingGoal()
        if (current != null && !alreadyThere && !editingGoalOverMain) {
            navController.navigate(target) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
}

private fun AppDestination.startGraph(): Any =
    when (this) {
        AppDestination.Auth -> AuthGraph
        AppDestination.Onboarding -> OnboardingGraph(OnboardingMode.FIRST_RUN)
        AppDestination.Main, AppDestination.Loading -> MainGraph
    }

private fun NavController.isEditingGoal(): Boolean =
    currentBackStack.value
        .firstOrNull { it.destination.hasRoute<OnboardingGraph>() }
        ?.toRoute<OnboardingGraph>()
        ?.mode == OnboardingMode.EDIT_GOAL

private fun NavController.openTab(tab: MainTab) {
    navigate(tab.route) {
        // One back stack per tab, restored on re-selection, rooted at the diary.
        popUpTo<DiaryRoute> { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

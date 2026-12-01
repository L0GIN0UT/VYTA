package app.vyta.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph
import androidx.navigation.NavHostController
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.presentation.app.RestoringEvent
import app.vyta.ui.auth.authDestinations
import app.vyta.ui.diary.diaryDestinations
import app.vyta.ui.food.foodDestinations
import app.vyta.ui.messages.UserMessageEffect
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.AboutRoute
import app.vyta.ui.nav.AuthGraph
import app.vyta.ui.nav.BottomObstruction
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.nav.LocalTabBarSpace
import app.vyta.ui.nav.MainGraph
import app.vyta.ui.nav.MainTab
import app.vyta.ui.nav.OnboardingGraph
import app.vyta.ui.nav.TabBarHeight
import app.vyta.ui.nav.VytaBottomBar
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.WelcomeRoute
import app.vyta.ui.nav.comingSoonDestination
import app.vyta.ui.onboarding.onboardingDestinations
import app.vyta.ui.profile.profileDestinations
import app.vyta.ui.progress.progressDestinations
import app.vyta.ui.restoring.RestoringDataScreen
import app.vyta.ui.restoring.toMode
import app.vyta.ui.scanner.scannerDestinations
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.flow.Flow

/**
 * The whole UI below the theme. [destination] (from AppStartViewModel) decides which root graph is shown;
 * nothing is composed until the first real destination arrives (the system splash is still up). After that the
 * content is never torn down again: a later [AppDestination.Loading] keeps showing the last real destination, so
 * the back stack and the screen state survive it.
 *
 * [onUndoEntry] is called with the entry id when the user presses "Отменить" on a logged-entry snackbar.
 */
@Composable
fun VytaApp(
    destination: AppDestination,
    userMessages: Flow<UserMessage>,
    modifier: Modifier = Modifier,
    onUndoEntry: (String) -> Unit = {},
    // Whether the phone has a connection; only the "restoring data" screen tells offline from failed with it.
    online: Boolean = true,
    onRestoringEvent: (RestoringEvent) -> Unit = {},
    // Hoisted so a test can drive navigation; production always uses the default.
    navController: NavHostController = rememberNavController(),
) {
    // The last real destination, remembered so that a later Loading does not tear the content down.
    var last by remember { mutableStateOf<AppDestination?>(null) }
    val shown = if (destination != AppDestination.Loading) destination else last
    SideEffect { if (destination != AppDestination.Loading) last = destination }
    if (shown == null) {
        Box(modifier = modifier.fillMaxSize().background(VytaTheme.colors.bg))
    } else if (shown is AppDestination.RestoringData) {
        // Not a graph: nothing to navigate in, and the graph below is rebuilt for the destination that follows.
        RestoringDataScreen(
            mode = shown.toMode(online),
            onRetry = { onRestoringEvent(RestoringEvent.Retry) },
            onContinue = { onRestoringEvent(RestoringEvent.ContinueWithoutSync) },
            modifier = modifier,
        )
    } else {
        VytaAppContent(shown, userMessages, onUndoEntry, navController, modifier)
    }
}

@Composable
private fun VytaAppContent(
    destination: AppDestination,
    userMessages: Flow<UserMessage>,
    onUndoEntry: (String) -> Unit,
    navController: NavHostController,
    modifier: Modifier,
) {
    val navigator = remember(navController) { VytaNavigator(navController) }
    val snackbarState = remember { SnackbarHostState() }
    val obstruction = remember { BottomObstruction() }
    // The graph first shown is the one that was resolved when the NavHost was created; later changes navigate.
    val startGraph = remember { destination.startGraph() }
    UserMessageEffect(userMessages, snackbarState, onUndoEntry)
    // A notice of the user who just signed out must not stay on screen over the sign-in.
    LaunchedEffect(destination) {
        if (destination == AppDestination.Auth) snackbarState.currentSnackbarData?.dismiss()
    }
    RootGraphEffect(navController, destination)

    val backStack by navController.currentBackStack.collectAsState()
    val selectedTab = backStack.selectedTab()

    CompositionLocalProvider(LocalBottomObstruction provides obstruction) {
        Scaffold(
            modifier = modifier,
            containerColor = VytaTheme.colors.bg,
            // Screens apply their own insets; the bottom bar handles the navigation-bar inset itself.
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                // Above a docked element of the screen (the scan dock) and, without a bottom bar, above the
                // navigation bar.
                VytaSnackbarHost(
                    state = snackbarState,
                    modifier =
                        Modifier
                            .then(
                                if (selectedTab ==
                                    null
                                ) {
                                    Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                                } else {
                                    Modifier
                                },
                            ).padding(bottom = obstruction.height),
                )
            },
            bottomBar = {
                // Slides in and out with the screen change instead of popping in, and never resizes the screens:
                // only the tab roots keep room for it (LocalTabBarSpace).
                val reduceMotion = LocalReduceMotion.current
                var lastTab by remember { mutableStateOf(selectedTab) }
                if (selectedTab != null) lastTab = selectedTab
                AnimatedVisibility(
                    visible = selectedTab != null,
                    enter = if (reduceMotion) EnterTransition.None else slideInVertically { it } + fadeIn(),
                    exit = if (reduceMotion) ExitTransition.None else slideOutVertically { it } + fadeOut(),
                ) {
                    VytaBottomBar(selected = lastTab, onSelect = { navController.openTab(it, selectedTab) })
                }
            },
        ) { _ ->
            val tabSpace = TabBarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            CompositionLocalProvider(LocalTabBarSpace provides tabSpace) {
                VytaNavHost(navController, navigator, startGraph, Modifier)
            }
        }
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
            onboardingDestinations()
        }
        navigation<MainGraph>(startDestination = DiaryRoute) {
            diaryDestinations(navigator)
            foodDestinations(navigator)
            scannerDestinations(navigator)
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
        if (current != null && !alreadyThere) {
            navController.navigate(target) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
}

private fun AppDestination.startGraph(): Any =
    when (this) {
        AppDestination.Auth -> AuthGraph

        AppDestination.Onboarding -> OnboardingGraph

        // Never asked for a graph: RestoringData is shown instead of the graphs (see VytaApp).
        AppDestination.Main, AppDestination.Loading, is AppDestination.RestoringData -> MainGraph
    }

/**
 * The tab of the topmost real screen. Sheets and dialogs are skipped, so the bar does not vanish (and the tab does
 * not lose its selection) behind a bottom sheet; a pushed screen has no tab, so the bar hides there.
 */
private fun List<NavBackStackEntry>.selectedTab(): MainTab? {
    val top = lastOrNull { it.destination !is DialogNavigator.Destination && it.destination !is NavGraph }
    return top?.destination?.let { current -> MainTab.entries.firstOrNull { current.hasRoute(it.route::class) } }
}

private fun NavController.openTab(tab: MainTab, selected: MainTab?) {
    if (tab == selected) {
        // Reselecting the current tab returns to its root.
        popBackStack(tab.route, inclusive = false)
        return
    }
    navigate(tab.route) {
        // One back stack per tab, restored on re-selection, rooted at the diary.
        popUpTo<DiaryRoute> { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

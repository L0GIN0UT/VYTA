package app.vyta.ui.food

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.vyta.shared.presentation.food.ManualFoodArgs
import app.vyta.shared.presentation.food.ManualFoodEffect
import app.vyta.shared.presentation.food.ManualFoodViewModel
import app.vyta.shared.presentation.food.ProductCardArgs
import app.vyta.shared.presentation.food.ProductCardEffect
import app.vyta.shared.presentation.food.ProductCardViewModel
import app.vyta.shared.presentation.food.SearchArgs
import app.vyta.shared.presentation.food.SearchViewModel
import app.vyta.ui.nav.ComingSoonFeature
import app.vyta.ui.nav.ManualFoodRoute
import app.vyta.ui.nav.ProductCardRoute
import app.vyta.ui.nav.SearchRoute
import app.vyta.ui.nav.VytaNavigator
import kotlinx.datetime.LocalDate
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Search, product card and manual food. */
fun NavGraphBuilder.foodDestinations(navigator: VytaNavigator) {
    composable<SearchRoute> { entry -> SearchDestination(entry, navigator) }
    composable<ProductCardRoute> { entry -> ProductCardDestination(entry, navigator) }
    composable<ManualFoodRoute> { entry -> ManualFoodDestination(entry, navigator) }
}

@Composable
private fun SearchDestination(entry: NavBackStackEntry, navigator: VytaNavigator) {
    val route = entry.toRoute<SearchRoute>()
    val date = LocalDate.parse(route.date)
    val viewModel = koinViewModel<SearchViewModel> { parametersOf(SearchArgs(route.slotKey)) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    SearchScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onBack = navigator::back,
        onOpenItem = { id -> navigator.openProduct(id, date, state.slotKey) },
        onManual = { prefill -> navigator.openManualFood(date, state.slotKey, prefill) },
        // No day and meal: the sheet would offer search, which is where the user already is.
        onScan = { navigator.openComingSoon(ComingSoonFeature.SCANNER) },
    )
}

@Composable
private fun ProductCardDestination(entry: NavBackStackEntry, navigator: VytaNavigator) {
    val route = entry.toRoute<ProductCardRoute>()
    val viewModel =
        koinViewModel<ProductCardViewModel> {
            parametersOf(ProductCardArgs(route.foodId, LocalDate.parse(route.date), route.slotKey))
        }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ProductCardEffect.Logged -> {
                    view.confirmHaptic()
                    navigator.backToDiary()
                }
            }
        }
    }
    ProductCardScreen(state = state, onEvent = viewModel::onEvent, onBack = navigator::back)
}

@Composable
private fun ManualFoodDestination(entry: NavBackStackEntry, navigator: VytaNavigator) {
    val route = entry.toRoute<ManualFoodRoute>()
    val date = LocalDate.parse(route.date)
    val viewModel = koinViewModel<ManualFoodViewModel> { parametersOf(ManualFoodArgs(route.prefillName)) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ManualFoodEffect.Saved -> {
                    navigator.openProductReplacingManualFood(
                        effect.foodId,
                        date,
                        route.slotKey,
                    )
                }
            }
        }
    }
    ManualFoodScreen(state = state, onEvent = viewModel::onEvent, onBack = navigator::back)
}

/** The "done" tick of the design: only on a meaningful commit (an entry was saved). */
private fun View.confirmHaptic() {
    val constant =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
    performHapticFeedback(constant)
}

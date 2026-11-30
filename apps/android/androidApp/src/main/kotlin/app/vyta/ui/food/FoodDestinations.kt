package app.vyta.ui.food

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.vyta.shared.presentation.food.ManualFoodArgs
import app.vyta.shared.presentation.food.ManualFoodEffect
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.ManualFoodViewModel
import app.vyta.shared.presentation.food.ProductCardArgs
import app.vyta.shared.presentation.food.ProductCardEffect
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardViewModel
import app.vyta.shared.presentation.food.SearchArgs
import app.vyta.shared.presentation.food.SearchEffect
import app.vyta.shared.presentation.food.SearchViewModel
import app.vyta.ui.nav.ManualFoodRoute
import app.vyta.ui.nav.ProductCardRoute
import app.vyta.ui.nav.SearchRoute
import app.vyta.ui.nav.VytaNavigator
import kotlinx.coroutines.flow.Flow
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
    // The text of the box comes straight from its own flow, not from the combined state.
    val query by viewModel.query.collectAsStateWithLifecycle()
    // A tapped catalog row is cached first; only then does its card open.
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is SearchEffect.OpenFood -> navigator.openProduct(effect.foodId, date, state.slotKey)
        }
    }
    SearchScreen(
        state = state.copy(query = query),
        onEvent = viewModel::onEvent,
        onBack = navigator::back,
        onOpenItem = { id -> navigator.openProduct(id, date, state.slotKey) },
        onManual = { prefill -> navigator.openManualFood(date, state.slotKey, prefill) },
        onScan = { navigator.openScanner(date, state.slotKey) },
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
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            ProductCardEffect.Logged -> {
                view.confirmHaptic()
                navigator.backToDiary()
            }
        }
    }
    // Back from "Изменить продукт": the card shows the edited values.
    var firstResume by remember { mutableStateOf(true) }
    LifecycleResumeEffect(viewModel) {
        if (firstResume) firstResume = false else viewModel.onEvent(ProductCardEvent.Refresh)
        onPauseOrDispose {}
    }
    ProductCardScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onBack = navigator::back,
        onEdit = { navigator.openManualFood(LocalDate.parse(route.date), route.slotKey, foodId = route.foodId) },
    )
}

@Composable
private fun ManualFoodDestination(entry: NavBackStackEntry, navigator: VytaNavigator) {
    val route = entry.toRoute<ManualFoodRoute>()
    val date = LocalDate.parse(route.date)
    val viewModel = koinViewModel<ManualFoodViewModel> { parametersOf(route.toArgs()) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val unitEditor by viewModel.unitEditor.collectAsStateWithLifecycle()
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is ManualFoodEffect.Saved -> {
                // An edit in place returns to the card it came from; a copy (or a new food) opens its own card.
                if (route.foodId != null && route.foodId == effect.foodId) {
                    navigator.back()
                } else {
                    navigator.openProductReplacingManualFood(effect.foodId, date, route.slotKey)
                }
            }
        }
    }
    ManualFoodScreen(
        // Text fields read the form and the unit editor from their own flows (no lag behind a keystroke).
        state = state.copy(form = form, unitEditor = unitEditor),
        onEvent = viewModel::onEvent,
        onBack = navigator::back,
    )
}

/** The scanner's draft values come in as text; without any of them the form starts from the name only. */
private fun ManualFoodRoute.toArgs(): ManualFoodArgs {
    val draftFields =
        listOf(
            prefillBrand,
            prefillGtin,
            prefillKcal,
            prefillProtein,
            prefillFat,
            prefillCarbs,
            prefillFiber,
            prefillSugar,
            prefillSalt,
        )
    val hasDraft = draftFields.any { it != null }
    val prefill =
        if (hasDraft || review) {
            ManualFoodPrefill(
                name = prefillName.orEmpty(),
                brand = prefillBrand.orEmpty(),
                gtin = prefillGtin.orEmpty(),
                kcal = prefillKcal.orEmpty(),
                protein = prefillProtein.orEmpty(),
                fat = prefillFat.orEmpty(),
                carbs = prefillCarbs.orEmpty(),
                fiber = prefillFiber.orEmpty(),
                sugar = prefillSugar.orEmpty(),
                salt = prefillSalt.orEmpty(),
            )
        } else {
            null
        }
    return ManualFoodArgs(prefillName, foodId, prefill, review)
}

/**
 * Handles one-shot effects only while the screen is at least started: an effect that arrives in the background
 * waits in the buffered channel and is handled when the user is back, so navigation never happens on a hidden screen.
 */
@Composable
private fun <T> CollectEffects(effects: Flow<T>, handle: (T) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(handle)
    LaunchedEffect(effects, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { effects.collect { current(it) } }
    }
}

/** The "done" tick of the design: only on a meaningful commit (an entry was saved). */
internal fun View.confirmHaptic() {
    val constant =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
    performHapticFeedback(constant)
}

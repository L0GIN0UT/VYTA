package app.vyta.ui.food

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.ManualFoodRoute
import app.vyta.ui.nav.ProductCardRoute
import app.vyta.ui.nav.SearchRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.VytaNavigator

/** Search, product card and manual food. Placeholders until the food slice. */
fun NavGraphBuilder.foodDestinations(navigator: VytaNavigator) {
    composable<SearchRoute> { FoodStub(R.string.search_stub_title, navigator::back) }
    composable<ProductCardRoute> { FoodStub(R.string.product_stub_title, navigator::back) }
    composable<ManualFoodRoute> { FoodStub(R.string.manual_food_stub_title, navigator::back) }
}

@Composable
private fun FoodStub(titleRes: Int, onBack: () -> Unit) {
    StubScreen(title = stringResource(titleRes), onBack = onBack)
}

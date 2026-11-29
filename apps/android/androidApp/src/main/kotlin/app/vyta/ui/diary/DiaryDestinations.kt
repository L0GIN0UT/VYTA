package app.vyta.ui.diary

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.MealEditRoute
import app.vyta.ui.nav.StubScreen
import app.vyta.ui.nav.VytaNavigator

/** The diary tab and the meal editor. Placeholders until the diary slice. */
fun NavGraphBuilder.diaryDestinations(navigator: VytaNavigator) {
    composable<DiaryRoute> { DiaryStub() }
    composable<MealEditRoute> { MealEditStub(onBack = navigator::back) }
}

@Composable
private fun DiaryStub() {
    StubScreen(title = stringResource(R.string.diary_stub_title), onBack = null)
}

@Composable
private fun MealEditStub(onBack: () -> Unit) {
    StubScreen(title = stringResource(R.string.meal_edit_stub_title), onBack = onBack)
}

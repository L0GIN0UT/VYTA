package app.vyta.ui.diary

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.vyta.ui.mealedit.MealEditScreen
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.MealEditRoute
import app.vyta.ui.nav.TabRoot
import app.vyta.ui.nav.VytaNavigator
import kotlinx.datetime.LocalDate

/** The diary tab and the meal editor. */
fun NavGraphBuilder.diaryDestinations(navigator: VytaNavigator) {
    composable<DiaryRoute> { TabRoot { DiaryScreen(navigator) } }
    copyToDestination(navigator)
    composable<MealEditRoute> { entry ->
        val route = entry.toRoute<MealEditRoute>()
        MealEditScreen(date = LocalDate.parse(route.date), slotKey = route.slotKey, navigator = navigator)
    }
}

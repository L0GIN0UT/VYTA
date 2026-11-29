package app.vyta.ui.nav

import androidx.navigation.NavController
import kotlinx.datetime.LocalDate

/**
 * The only way a feature opens a screen of another feature, so features never import each other's routes.
 * Switching between the root graphs is not here on purpose: AppStartViewModel owns that.
 */
class VytaNavigator(
    private val controller: NavController,
) {
    fun back() {
        controller.popBackStack()
    }

    fun openRegister() = controller.navigate(RegisterRoute)

    fun openLogin() = controller.navigate(LoginRoute)

    fun openEditGoal() = controller.navigate(OnboardingGraph(OnboardingMode.EDIT_GOAL))

    fun openMealEdit(date: LocalDate, slotKey: String) = controller.navigate(MealEditRoute(date.toString(), slotKey))

    fun openSearch(date: LocalDate, slotKey: String?) = controller.navigate(SearchRoute(date.toString(), slotKey))

    fun openProduct(
        foodId: String,
        date: LocalDate,
        slotKey: String,
    ) = controller.navigate(ProductCardRoute(foodId, date.toString(), slotKey))

    fun openManualFood(
        date: LocalDate,
        slotKey: String,
        prefillName: String? = null,
    ) = controller.navigate(ManualFoodRoute(date.toString(), slotKey, prefillName))

    fun openComingSoon(feature: ComingSoonFeature) = controller.navigate(ComingSoonRoute(feature))

    /** Back to the diary, dropping everything pushed above it (after a product was logged). */
    fun backToDiary() {
        controller.popBackStack(DiaryRoute, inclusive = false)
    }
}

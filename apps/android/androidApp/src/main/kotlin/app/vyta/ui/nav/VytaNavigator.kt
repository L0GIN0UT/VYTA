package app.vyta.ui.nav

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import kotlinx.datetime.LocalDate

/**
 * The only way a feature opens a screen of another feature, so features never import each other's routes.
 * Switching between the root graphs is not here on purpose: AppStartViewModel owns that.
 */
class VytaNavigator(
    private val controller: NavController,
) {
    /**
     * Pops one screen. Ignored unless the current screen is resumed: a second tap during the exit animation (or a
     * double tap) would otherwise pop the screen below as well.
     */
    fun back() {
        if (controller.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
            controller.popBackStack()
        }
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

    /** [date] and [slotKey] let the sheet offer search and manual entry for the meal the user was adding to. */
    fun openComingSoon(
        feature: ComingSoonFeature,
        date: LocalDate? = null,
        slotKey: String? = null,
    ) = controller.navigate(ComingSoonRoute(feature, date?.toString(), slotKey))

    /** Back to the diary, dropping everything pushed above it (after a product was logged). */
    fun backToDiary() {
        controller.popBackStack(DiaryRoute, inclusive = false)
    }
}

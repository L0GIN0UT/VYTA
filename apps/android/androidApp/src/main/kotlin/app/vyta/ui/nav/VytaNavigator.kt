package app.vyta.ui.nav

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.ui.profile.ChangePasswordRoute
import kotlinx.datetime.LocalDate

/**
 * The only way a feature opens a screen of another feature, so features never import each other's routes.
 * Switching between the root graphs is not here on purpose: AppStartViewModel owns that.
 *
 * Every call is ignored unless the current screen is resumed: a double tap (or a tap during the exit animation)
 * would otherwise push the same screen twice or pop the one below as well.
 */
@Suppress("TooManyFunctions") // one entry point per screen is the point of this class
class VytaNavigator(
    private val controller: NavController,
) {
    private val isResumed: Boolean
        get() = controller.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED

    private fun <T : Any> go(route: T) {
        if (isResumed) controller.navigate(route)
    }

    fun back() {
        if (isResumed) controller.popBackStack()
    }

    fun openRegister() = go(RegisterRoute)

    fun openLogin() = go(LoginRoute)

    /** Opens any route that has no dedicated method (the profile's sub-screens live in `ui.settings`). */
    fun <T : Any> open(route: T) = go(route)

    fun openChangePassword() = go(ChangePasswordRoute)

    /** The Progress tab, as the bottom bar would open it: keeps one back stack per tab. */
    fun openProgress() {
        if (!isResumed) return
        controller.navigate(ProgressRoute) {
            popUpTo<DiaryRoute> { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    /** The weigh-in sheet; [date] null is today, [edit] opens it to correct an existing weigh-in. */
    fun openWeighIn(date: LocalDate? = null, edit: Boolean = false) = go(WeighInRoute(date?.toString(), edit))

    fun openMealEdit(date: LocalDate, slotKey: String) = go(MealEditRoute(date.toString(), slotKey))

    fun openCopyTo(date: LocalDate, slotKey: String?) = go(CopyToRoute(date.toString(), slotKey))

    fun openSearch(date: LocalDate, slotKey: String?) = go(SearchRoute(date.toString(), slotKey))

    fun openProduct(
        foodId: String,
        date: LocalDate,
        slotKey: String,
    ) = go(ProductCardRoute(foodId, date.toString(), slotKey))

    fun openManualFood(
        date: LocalDate,
        slotKey: String,
        prefillName: String? = null,
        foodId: String? = null,
    ) = go(ManualFoodRoute(date.toString(), slotKey, prefillName, foodId))

    /**
     * The manual form started from a scanner draft ([review]: its values are unconfirmed). Returns whether the form
     * was opened: a call while the screen is not resumed is ignored, like every other one.
     */
    fun openManualFood(
        date: LocalDate,
        slotKey: String,
        prefill: ManualFoodPrefill,
        review: Boolean,
    ): Boolean {
        if (!isResumed) return false
        controller.navigate(draftRoute(date, slotKey, prefill, review))
        return true
    }

    private fun draftRoute(
        date: LocalDate,
        slotKey: String,
        prefill: ManualFoodPrefill,
        review: Boolean,
    ) = ManualFoodRoute(
        date = date.toString(),
        slotKey = slotKey,
        prefillName = prefill.name.ifEmpty { null },
        prefillBrand = prefill.brand.ifEmpty { null },
        prefillGtin = prefill.gtin.ifEmpty { null },
        prefillKcal = prefill.kcal.ifEmpty { null },
        prefillProtein = prefill.protein.ifEmpty { null },
        prefillFat = prefill.fat.ifEmpty { null },
        prefillCarbs = prefill.carbs.ifEmpty { null },
        prefillFiber = prefill.fiber.ifEmpty { null },
        prefillSugar = prefill.sugar.ifEmpty { null },
        prefillSalt = prefill.salt.ifEmpty { null },
        review = review,
    )

    /** The camera scanner for [date]; [slotKey] is the meal the user came from (null: by the time of day). */
    fun openScanner(date: LocalDate, slotKey: String?) = go(ScannerRoute(date.toString(), slotKey))

    /**
     * After a manual food was saved: its card replaces the form, so back from the card does not return to a form
     * whose food already exists (saving again would create a duplicate).
     */
    fun openProductReplacingManualFood(
        foodId: String,
        date: LocalDate,
        slotKey: String,
    ) {
        // No resumed check: this is the result of a finished save (an effect), not a tap that might arrive twice.
        controller.navigate(ProductCardRoute(foodId, date.toString(), slotKey)) {
            popUpTo<ManualFoodRoute> { inclusive = true }
        }
    }

    /** [date] and [slotKey] let the sheet offer search and manual entry for the meal the user was adding to. */
    fun openComingSoon(
        feature: ComingSoonFeature,
        date: LocalDate? = null,
        slotKey: String? = null,
    ) = go(ComingSoonRoute(feature, date?.toString(), slotKey))

    /**
     * From the "Скоро" sheet: opens search and removes the sheet in one navigation, so there is no half-popped
     * state in which a second tap could push twice.
     */
    fun openSearchReplacingSheet(date: LocalDate, slotKey: String?) =
        replaceSheetWith(SearchRoute(date.toString(), slotKey))

    fun openManualFoodReplacingSheet(date: LocalDate, slotKey: String) =
        replaceSheetWith(ManualFoodRoute(date.toString(), slotKey, null))

    private fun <T : Any> replaceSheetWith(route: T) {
        if (!isResumed) return
        controller.navigate(route) { popUpTo<ComingSoonRoute> { inclusive = true } }
    }

    /** Back to the diary, dropping everything pushed above it (after a product was logged). */
    fun backToDiary() {
        controller.popBackStack(DiaryRoute, inclusive = false)
    }
}

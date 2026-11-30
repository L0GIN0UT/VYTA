package app.vyta.ui.nav

import kotlinx.serialization.Serializable

/*
 * Every route of the app, fixed here so feature slices only fill in screens. Routes are type-safe
 * (@Serializable) and carry primitives only: dates are ISO strings (yyyy-MM-dd), never platform types.
 * Three root graphs are switched by AppStartViewModel; screens never navigate across graphs.
 */

// --- Auth graph -------------------------------------------------------------------------------------------

@Serializable
data object AuthGraph

@Serializable
data object WelcomeRoute

@Serializable
data object RegisterRoute

@Serializable
data object LoginRoute

// --- Onboarding graph (also pushed over Main to edit the goal) --------------------------------------------

@Serializable
enum class OnboardingMode { FIRST_RUN, EDIT_GOAL }

@Serializable
data class OnboardingGraph(
    val mode: OnboardingMode = OnboardingMode.FIRST_RUN,
)

@Serializable
data object AboutRoute

@Serializable
data object ActivityRoute

@Serializable
data object GoalRoute

@Serializable
data object PlanResultRoute

// --- Main graph: tabs ---------------------------------------------------------------------------------------

@Serializable
data object MainGraph

@Serializable
data object DiaryRoute

@Serializable
data object ProgressRoute

@Serializable
data object ProfileRoute

// --- Main graph: pushed screens ---------------------------------------------------------------------------

@Serializable
data class MealEditRoute(
    val date: String,
    val slotKey: String,
)

@Serializable
data class SearchRoute(
    val date: String,
    val slotKey: String? = null,
)

@Serializable
data class ProductCardRoute(
    val foodId: String,
    val date: String,
    val slotKey: String,
)

@Serializable
data class ManualFoodRoute(
    val date: String,
    val slotKey: String,
    val prefillName: String? = null,
    /** An existing food to edit; null creates a new one. */
    val foodId: String? = null,
)

/** Features whose entry points exist in the UI before the feature does; they open a "Скоро" sheet. */
@Serializable
enum class ComingSoonFeature { SCANNER, PHOTO, WEIGHT, PROGRESS, ADMIN }

@Serializable
data class ComingSoonRoute(
    val feature: ComingSoonFeature,
    /** Day and meal slot the user came from; with them the sheet can offer search and manual entry. */
    val date: String? = null,
    val slotKey: String? = null,
)

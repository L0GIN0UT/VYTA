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

// --- Onboarding graph (first run only; the goal is edited on its own screen of the main graph) -------------

@Serializable
data object OnboardingGraph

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

/** "Копировать день…" (no [slotKey]) or "Копировать <приём> в…": a sheet over the screen it came from. */
@Serializable
data class CopyToRoute(
    val date: String,
    val slotKey: String? = null,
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
    /** A scanner draft: the form starts filled with these (text as typed; primitives only, like every route). */
    val prefillBrand: String? = null,
    val prefillGtin: String? = null,
    val prefillKcal: String? = null,
    val prefillProtein: String? = null,
    val prefillFat: String? = null,
    val prefillCarbs: String? = null,
    val prefillFiber: String? = null,
    val prefillSugar: String? = null,
    val prefillSalt: String? = null,
    /** The draft is unconfirmed: the form asks to check it against the pack. */
    val review: Boolean = false,
)

@Serializable
data class ScannerRoute(
    val date: String,
    /** The meal the user came from; null: the meal of the time of day. */
    val slotKey: String? = null,
)

/**
 * The weigh-in sheet over the screen it came from. [date] is the day to show (null: today); [edit] means the user
 * came to correct an existing weigh-in, so the date is fixed text instead of the Сегодня / Вчера / Другой день choice.
 */
@Serializable
data class WeighInRoute(
    val date: String? = null,
    val edit: Boolean = false,
)

/** Features whose entry points exist in the UI before the feature does; they open a "Скоро" sheet. */
@Serializable
enum class ComingSoonFeature { PHOTO, WEIGHT, PROGRESS, ADMIN }

@Serializable
data class ComingSoonRoute(
    val feature: ComingSoonFeature,
    /** Day and meal slot the user came from; with them the sheet can offer search and manual entry. */
    val date: String? = null,
    val slotKey: String? = null,
)

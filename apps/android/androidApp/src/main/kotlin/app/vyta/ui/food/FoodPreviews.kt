@file:Suppress("TooManyFunctions", "MagicNumber") // one preview per state

package app.vyta.ui.food

import androidx.compose.runtime.Composable
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.LastPortion
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.ListedKind
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.food.SearchTab
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.FieldError
import app.vyta.shared.presentation.food.FormError
import app.vyta.shared.presentation.food.KcalMismatchPrompt
import app.vyta.shared.presentation.food.LoggingDay
import app.vyta.shared.presentation.food.ManualFoodField
import app.vyta.shared.presentation.food.ManualFoodForm
import app.vyta.shared.presentation.food.ManualFoodUiState
import app.vyta.shared.presentation.food.ManualUnit
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchSlot
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.shared.presentation.food.SharingState
import app.vyta.shared.presentation.food.SlotOption
import app.vyta.shared.presentation.food.UnitEditor
import app.vyta.shared.presentation.food.UnitOption
import app.vyta.ui.preview.PhoneThemePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus

private val buckwheat = Nutrients(343.0, 12.6, 3.3, 62.1, fiber = 10.3, sugar = 1.3, salt = 0.05)
private val slots =
    listOf(
        SlotOption(MealSlotKeys.BREAKFAST, "Завтрак"),
        SlotOption(MealSlotKeys.LUNCH, "Обед"),
        SlotOption(MealSlotKeys.DINNER, "Ужин"),
        SlotOption(MealSlotKeys.SNACK, "Перекус"),
    )

private fun item(
    id: String,
    name: String,
    brand: String?,
    kcal: Double,
    favorite: Boolean = false,
) = FoodListItem(id, ListedKind.FOOD, name, brand, kcal, favorite)

private val results =
    listOf(
        item("1", "Гречка ядрица, сухая", "Увелка", 343.0, favorite = true),
        item("2", "Гречка отварная", null, 110.0),
        item("3", "Хлебцы гречневые цельнозерновые с семенами льна и подсолнечника", "Хлебный дом", 330.0),
        FoodListItem("4", ListedKind.RECIPE, "Каша гречневая на молоке", null, 115.0, false),
    )

private fun searchState(
    content: SearchContent,
    query: String = "греч",
    tab: SearchTab = SearchTab.ALL,
) = SearchUiState(
    query,
    tab,
    MealSlotKeys.DINNER,
    content,
    date = PREVIEW_DAY,
    today = PREVIEW_DAY,
    slots = slots.map { SearchSlot(it.key, it.name) },
)

@PhoneThemePreviews
@Composable
private fun SearchResultsPreview() {
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Results(results, suggestsRecent = false)),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

@PhoneThemePreviews
@Composable
private fun SearchRecentPreview() {
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Results(results.take(2), suggestsRecent = true), query = ""),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

/** Recent foods with the last portion and the one-tap "+" (one of them from yesterday, one in units). */
@PhoneThemePreviews
@Composable
private fun SearchQuickAddPreview() {
    val last =
        mapOf(
            "1" to LastPortion(ItemQuantity.Mass(150.0), Portion.Grams(150.0), 515, PREVIEW_DAY),
            "2" to
                LastPortion(
                    ItemQuantity.Household("u", "стаканчик", 2.0, 125.0),
                    Portion.OfUnit("u", 2.0),
                    275,
                    PREVIEW_DAY.minus(1, DateTimeUnit.DAY),
                ),
        )
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Results(results.take(3), suggestsRecent = true), query = "")
                .copy(lastPortions = last),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

/** A tab with nothing similar: says so and offers searching everywhere; no "add your own" card. */
@PhoneThemePreviews
@Composable
private fun SearchEmptyTabPreview() {
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Empty.NoMatches("борщ"), query = "борщ", tab = SearchTab.FAVORITES),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

@PhoneThemePreviews
@Composable
private fun SearchNoMatchesPreview() {
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Empty.NoMatches("пудинг чиа с манго"), query = "пудинг чиа с манго"),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

@PhoneThemePreviews
@Composable
private fun SearchFavoritesEmptyPreview() {
    VytaTheme {
        SearchScreen(
            searchState(SearchContent.Empty.NothingYet(SearchTab.FAVORITES), query = "", tab = SearchTab.FAVORITES),
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

@Suppress("LongParameterList") // every argument is one knob of a preview state
internal fun ready(
    name: String = "Гречка ядрица, сухая",
    brand: String? = "Увелка",
    quantity: Double = 91.0,
    unit: UnitOption? = null,
    detailsExpanded: Boolean = true,
    remaining: Int? = 1418,
    error: ProductCardError? = null,
    units: List<UnitOption> = listOf(UnitOption("pack", "упаковка", 800.0), UnitOption("spoon", "ст. л.", 17.0)),
    gtin: String? = null,
    loggingDay: LoggingDay? = null,
    source: CardSource? = null,
    sharing: SharingState? = null,
): ProductCardUiState.Ready {
    val portion = unit?.let { Portion.OfUnit(it.id, quantity) } ?: Portion.Grams(quantity)
    val foodUnit =
        unit?.let {
            app.vyta.shared.food
                .FoodUnit(it.id, "f", it.name, it.grams)
        }
    return ProductCardUiState.Ready(
        name = name,
        brand = brand,
        per100 = buckwheat,
        isFavorite = true,
        canFavorite = true,
        units = units,
        selectedUnitId = unit?.id,
        quantity = quantity,
        quantityStep = if (unit == null) 10.0 else 0.5,
        quantityMin = if (unit == null) 1.0 else 0.1,
        quantityMax = 5000.0,
        preview = PortionPreview.of(buckwheat, portion, foodUnit),
        slots = slots,
        slotKey = MealSlotKeys.DINNER,
        remainingAfterKcal = remaining,
        detailsExpanded = detailsExpanded,
        saving = false,
        error = error,
        source = source,
        sharing = sharing,
        loggingDay = loggingDay,
        gtin = gtin,
    )
}

@VytaPreviews
@Composable
private fun ProductCardPreview() {
    VytaTheme { ProductCardScreen(ready(), onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ProductCardUnitOverPlanPreview() {
    VytaTheme {
        ProductCardScreen(
            ready(
                name = "Хлебцы гречневые цельнозерновые с семенами льна и подсолнечника",
                brand = "Хлебный дом",
                quantity = 5.5,
                unit = UnitOption("pack", "упаковка", 800.0),
                detailsExpanded = false,
                remaining = -420,
                error = ProductCardError.FAILED,
            ),
            onEvent = {},
            onBack = {},
        )
    }
}

@VytaPreviews
@Composable
private fun ProductCardNoPlanInvalidPreview() {
    VytaTheme { ProductCardScreen(ready(quantity = 0.0, remaining = null), onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ProductCardUnavailablePreview() {
    VytaTheme { ProductCardScreen(ProductCardUiState.Unavailable, onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ProductCardNotFoundPreview() {
    VytaTheme { ProductCardScreen(ProductCardUiState.NotFound, onEvent = {}, onBack = {}) }
}

@Suppress("LongParameterList") // every argument is one knob of a preview state
internal fun manual(
    form: ManualFoodForm = ManualFoodForm(),
    errors: Map<ManualFoodField, FieldError> = emptyMap(),
    formError: FormError? = null,
    details: Boolean = false,
    units: List<ManualUnit> = emptyList(),
    editor: UnitEditor? = null,
    mismatch: KcalMismatchPrompt? = null,
) = ManualFoodUiState(form, errors, formError, details, units, editor, mismatch, saving = false)

internal val filled =
    ManualFoodForm(
        name = "Хлебцы цельнозерновые с семенами льна и подсолнечника",
        brand = "Лавка ржи",
        gtin = "4006381333931",
        kcal = "341",
        protein = "11,5",
        fat = "2,8",
        carbs = "66,0",
        fiber = "7,0",
        sugar = "2,1",
        salt = "1,2",
    )

@VytaPreviews
@Composable
private fun ManualFoodEmptyPreview() {
    VytaTheme { ManualFoodScreen(manual(ManualFoodForm(name = "пудинг чиа")), onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ManualFoodReviewPreview() {
    VytaTheme {
        ManualFoodScreen(
            manual(
                ManualFoodForm(name = "Хлебцы цельнозерновые", gtin = "4607098765437", kcal = "310", protein = "11,5"),
            ).copy(review = true),
            onEvent = {},
            onBack = {},
        )
    }
}

@VytaPreviews
@Composable
private fun ManualFoodErrorsPreview() {
    VytaTheme {
        ManualFoodScreen(
            manual(
                form = filled.copy(name = "", gtin = "460701234", kcal = "280", fiber = "abc"),
                errors =
                    mapOf(
                        ManualFoodField.NAME to FieldError.REQUIRED,
                        ManualFoodField.GTIN to FieldError.GTIN_LENGTH,
                        ManualFoodField.FIBER to FieldError.NOT_A_NUMBER,
                    ),
                details = true,
                mismatch = KcalMismatchPrompt(280.0, 349),
            ),
            onEvent = {},
            onBack = {},
        )
    }
}

@VytaPreviews
@Composable
private fun ManualFoodFilledPreview() {
    VytaTheme {
        ManualFoodScreen(
            manual(
                form = filled,
                formError = FormError.MACROS_EXCEED_WEIGHT,
                details = true,
                units = listOf(ManualUnit("ломтик", 30.0), ManualUnit("упаковка", 150.0)),
                editor = UnitEditor("ложка", "1700"),
                errors = mapOf(ManualFoodField.UNIT_GRAMS to FieldError.UNIT_TOO_HEAVY),
            ),
            onEvent = {},
            onBack = {},
        )
    }
}

/** The fixed day previews show ("29 ноября 2026"). */
internal val PREVIEW_DAY = kotlinx.datetime.LocalDate(2026, 11, 29)

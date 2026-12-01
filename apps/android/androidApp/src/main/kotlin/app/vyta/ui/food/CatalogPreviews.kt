@file:Suppress("TooManyFunctions", "MagicNumber") // one preview per state

package app.vyta.ui.food

import androidx.compose.runtime.Composable
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.ListedKind
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.food.SearchTab
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ManualFoodForm
import app.vyta.shared.presentation.food.ManualFoodUiState
import app.vyta.shared.presentation.food.ManualUnit
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.shared.presentation.food.ShareAction
import app.vyta.shared.presentation.food.SharingDialog
import app.vyta.shared.presentation.food.SharingState
import app.vyta.shared.presentation.food.SlotOption
import app.vyta.shared.presentation.food.UnitOption
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

private val grechka = Nutrients(343.0, 12.6, 3.3, 62.1, fiber = 10.3, sugar = 1.3, salt = 0.05)
private val mealSlots =
    listOf(
        SlotOption(MealSlotKeys.BREAKFAST, "Завтрак"),
        SlotOption(MealSlotKeys.LUNCH, "Обед"),
        SlotOption(MealSlotKeys.DINNER, "Ужин"),
        SlotOption(MealSlotKeys.SNACK, "Перекус"),
    )

@Suppress("LongParameterList") // preview fixture: every knob is a defaulted state field
private fun card(
    source: CardSource? = null,
    sharing: SharingState? = null,
    dialog: SharingDialog? = null,
    brand: String? = "Мистраль",
    name: String = "Гречка ядрица, сухая",
    medianCount: Int? = null,
) = ProductCardUiState.Ready(
    name = name,
    brand = brand,
    per100 = grechka,
    isFavorite = false,
    canFavorite = true,
    units = listOf(UnitOption("pack", "упаковка", 800.0)),
    selectedUnitId = null,
    quantity = 91.0,
    quantityStep = 10.0,
    quantityMin = 1.0,
    quantityMax = 5000.0,
    preview = PortionPreview.of(grechka, Portion.Grams(91.0), null),
    slots = mealSlots,
    slotKey = MealSlotKeys.DINNER,
    remainingAfterKcal = 1418,
    detailsExpanded = true,
    saving = false,
    error = null,
    source = source,
    medianCount = medianCount,
    sharing = sharing,
    sharingDialog = dialog,
)

@Composable
private fun CardPreviewOf(state: ProductCardUiState) {
    VytaTheme { ProductCardScreen(state, onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ProductSourceVytaPreview() = CardPreviewOf(card(source = CardSource.VYTA_CATALOG))

@VytaPreviews
@Composable
private fun ProductSourceReferencePreview() = CardPreviewOf(card(source = CardSource.REFERENCE, brand = null))

@VytaPreviews
@Composable
private fun ProductSourceOffMedianPreview() =
    CardPreviewOf(card(source = CardSource.OFF_MEDIAN, name = "Ряженка 4 %", brand = null, medianCount = 37))

/** Worst case: a five-digit-looking count (1 284) at 200% font scale wraps the chip over two lines. */
@VytaPreviews
@Composable
private fun ProductSourceOffMedianLargeCountPreview() =
    CardPreviewOf(card(source = CardSource.OFF_MEDIAN, name = "Творог 5 %", brand = null, medianCount = 1284))

@VytaPreviews
@Composable
private fun ProductSourceOffPreview() = CardPreviewOf(card(source = CardSource.OPEN_FOOD_FACTS))

@VytaPreviews
@Composable
private fun OwnPrivatePreview() =
    CardPreviewOf(card(CardSource.OWN, SharingState(FoodStatus.PRIVATE, ShareAction.OFFER), brand = "Лавка ржи"))

@VytaPreviews
@Composable
private fun OwnQueuedPreview() =
    CardPreviewOf(card(CardSource.OWN, SharingState(FoodStatus.PENDING, ShareAction.WITHDRAW_REQUEST, queued = true)))

@VytaPreviews
@Composable
private fun OwnPendingPreview() =
    CardPreviewOf(card(CardSource.OWN, SharingState(FoodStatus.PENDING, ShareAction.WITHDRAW_REQUEST)))

@VytaPreviews
@Composable
private fun OwnApprovedPreview() =
    CardPreviewOf(
        card(CardSource.OWN, SharingState(FoodStatus.APPROVED, ShareAction.REMOVE_FROM_CATALOG, canEdit = true)),
    )

@VytaPreviews
@Composable
private fun OwnRejectedPreview() =
    CardPreviewOf(card(CardSource.OWN, SharingState(FoodStatus.REJECTED, ShareAction.OFFER, canEdit = true)))

@VytaPreviews
@Composable
private fun OwnHiddenPreview() = CardPreviewOf(card(CardSource.OWN, SharingState(FoodStatus.HIDDEN, null)))

@VytaPreviews
@Composable
private fun OwnConsentDialogPreview() =
    CardPreviewOf(
        card(CardSource.OWN, SharingState(FoodStatus.PRIVATE, ShareAction.OFFER), dialog = SharingDialog.CONSENT_OFFER),
    )

@VytaPreviews
@Composable
private fun OwnRemoveDialogPreview() =
    CardPreviewOf(
        card(
            CardSource.OWN,
            SharingState(FoodStatus.APPROVED, ShareAction.REMOVE_FROM_CATALOG, canEdit = true),
            dialog = SharingDialog.CONFIRM_REMOVE,
        ),
    )

private val local =
    listOf(
        FoodListItem("1", ListedKind.FOOD, "Гречка ядрица, сухая", "Увелка", 343.0, true),
        FoodListItem("2", ListedKind.FOOD, "Гречка отварная", null, 110.0, false),
    )
private val remote =
    listOf(
        FoodListItem(
            "c1",
            ListedKind.FOOD,
            "Гречка Мистраль, ядрица",
            null,
            343.0,
            false,
            isCatalog = true,
            fromOpenFoodFacts = true,
        ),
        FoodListItem(
            "c2",
            ListedKind.FOOD,
            "Крупа гречневая, быстрорастворимая",
            null,
            335.0,
            false,
            isCatalog = true,
        ),
    )

private fun search(
    content: SearchContent,
    catalog: CatalogSearchState,
    query: String = "греч",
) = SearchUiState(query, SearchTab.ALL, MealSlotKeys.DINNER, content, catalog)

@Composable
private fun SearchPreviewOf(state: SearchUiState) {
    VytaTheme {
        SearchScreen(
            state,
            onEvent = {},
            onBack = {},
            onOpenItem = {},
            onManual = {},
            onScan = {},
            requestFocus = false,
        )
    }
}

@VytaPreviews
@Composable
private fun SearchCatalogResultsPreview() =
    SearchPreviewOf(search(SearchContent.Results(local, false), CatalogSearchState.Results(remote)))

@VytaPreviews
@Composable
private fun SearchCatalogLoadingPreview() =
    SearchPreviewOf(search(SearchContent.Results(local, false), CatalogSearchState.Loading))

@VytaPreviews
@Composable
private fun SearchCatalogOnlyLoadingPreview() =
    SearchPreviewOf(search(SearchContent.Loading, CatalogSearchState.Loading))

@VytaPreviews
@Composable
private fun SearchCatalogOnlyResultsPreview() =
    SearchPreviewOf(search(SearchContent.Results(emptyList(), false), CatalogSearchState.Results(remote)))

@VytaPreviews
@Composable
private fun SearchOfflinePreview() =
    SearchPreviewOf(search(SearchContent.Results(local, false), CatalogSearchState.Offline))

@VytaPreviews
@Composable
private fun SearchPausedPreview() =
    SearchPreviewOf(search(SearchContent.Results(local, false), CatalogSearchState.Paused))

@VytaPreviews
@Composable
private fun SearchCatalogEmptyPreview() =
    SearchPreviewOf(
        search(
            SearchContent.Empty.NoMatches("пудинг чиа с манго"),
            CatalogSearchState.Results(emptyList()),
            query = "пудинг чиа с манго",
        ),
    )

@VytaPreviews
@Composable
private fun SearchEmptyOfflinePreview() =
    SearchPreviewOf(
        search(
            SearchContent.Empty.NoMatches("пудинг чиа с манго"),
            CatalogSearchState.Offline,
            query = "пудинг чиа с манго",
        ),
    )

@VytaPreviews
@Composable
private fun SearchEmptyPausedPreview() =
    SearchPreviewOf(
        search(
            SearchContent.Empty.NoMatches("пудинг чиа с манго"),
            CatalogSearchState.Paused,
            query = "пудинг чиа с манго",
        ),
    )

private val filledForm =
    ManualFoodForm(
        name = "Хлебцы цельнозерновые с семенами льна и подсолнечника",
        brand = "Лавка ржи",
        gtin = "4607098765437",
        kcal = "341",
        protein = "11,5",
        fat = "2,8",
        carbs = "66,0",
    )

private fun manualShare(on: Boolean, consent: Boolean = false) =
    ManualFoodUiState(
        form = filledForm,
        errors = emptyMap(),
        formError = null,
        detailsExpanded = false,
        units = listOf(ManualUnit("ломтик", 30.0)),
        unitEditor = null,
        mismatch = null,
        saving = false,
        shareRequested = on,
        consentOpen = consent,
    )

@VytaPreviews
@Composable
private fun ManualShareOffPreview() {
    VytaTheme { ManualFoodScreen(manualShare(on = false), onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ManualShareOnPreview() {
    VytaTheme { ManualFoodScreen(manualShare(on = true), onEvent = {}, onBack = {}) }
}

@VytaPreviews
@Composable
private fun ManualShareConsentPreview() {
    VytaTheme { ManualFoodScreen(manualShare(on = true, consent = true), onEvent = {}, onBack = {}) }
}

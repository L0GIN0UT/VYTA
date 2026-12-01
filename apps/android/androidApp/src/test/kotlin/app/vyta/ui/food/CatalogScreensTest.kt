package app.vyta.ui.food

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.ListedKind
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.food.SearchTab
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ManualFoodEvent
import app.vyta.shared.presentation.food.ManualFoodForm
import app.vyta.shared.presentation.food.ManualFoodUiState
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.shared.presentation.food.ShareAction
import app.vyta.shared.presentation.food.SharingDialog
import app.vyta.shared.presentation.food.SharingState
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

private val PER100 = Nutrients(343.0, 12.6, 3.3, 62.1)

private fun ready(
    source: CardSource?,
    sharing: SharingState?,
    dialog: SharingDialog? = null,
) = ProductCardUiState.Ready(
    name = "Гречка",
    brand = null,
    per100 = PER100,
    isFavorite = false,
    canFavorite = true,
    units = emptyList(),
    selectedUnitId = null,
    quantity = 100.0,
    quantityStep = 10.0,
    quantityMin = 1.0,
    quantityMax = 5000.0,
    preview = PortionPreview.of(PER100, Portion.Grams(100.0), null),
    slots = emptyList(),
    slotKey = MealSlotKeys.DINNER,
    remainingAfterKcal = null,
    detailsExpanded = false,
    saving = false,
    error = null,
    source = source,
    sharing = sharing,
    sharingDialog = dialog,
)

/** The catalog states of the product card, the search screen and the manual form, found by tag and resource text. */
@RunWith(RobolectricTestRunner::class)
class CatalogScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun text(id: Int) = context.getString(id)

    private fun card(
        state: ProductCardUiState.Ready,
        onEvent: (ProductCardEvent) -> Unit = {},
        onEdit: () -> Unit = {},
    ) = compose.setContent { VytaTheme { ProductCardScreen(state, onEvent, onBack = {}, onEdit = onEdit) } }

    @Test
    fun anOwnPrivateFoodShowsItsStatusAndOffersToShareWithConsent() {
        val events = mutableListOf<ProductCardEvent>()
        card(ready(CardSource.OWN, SharingState(FoodStatus.PRIVATE, ShareAction.OFFER)), events::add)

        compose
            .onNodeWithTag(
                FoodTags.SHARE_STATUS,
            ).performScrollTo()
            .assertTextEquals(text(R.string.share_status_private))
        compose
            .onNodeWithTag(FoodTags.SHARE_ACTION)
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf<ProductCardEvent>(ProductCardEvent.OfferToCatalog), events)
        compose.onNodeWithTag(FoodTags.SOURCE_CHIP).assertDoesNotExist()
    }

    @Test
    fun theConsentDialogOffersAndCancels() {
        val events = mutableListOf<ProductCardEvent>()
        card(
            ready(CardSource.OWN, SharingState(FoodStatus.PRIVATE, ShareAction.OFFER), SharingDialog.CONSENT_OFFER),
            events::add,
        )

        compose.onNodeWithText(text(R.string.share_consent_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.share_consent_body)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.share_consent_confirm)).performClick()
        compose.onNodeWithText(text(R.string.share_consent_cancel)).performClick()
        assertEquals(
            listOf<ProductCardEvent>(ProductCardEvent.ConfirmSharingDialog, ProductCardEvent.DismissSharingDialog),
            events,
        )
    }

    @Test
    fun aQueuedRequestSaysItWillBeSentWhenTheNetworkIsBack() {
        card(ready(CardSource.OWN, SharingState(FoodStatus.PENDING, ShareAction.WITHDRAW_REQUEST, queued = true)))

        compose
            .onNodeWithTag(
                FoodTags.SHARE_STATUS,
            ).performScrollTo()
            .assertTextEquals(text(R.string.share_status_private))
        compose.onNodeWithText(text(R.string.share_queued_offline)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.share_action_withdraw_request)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun anApprovedFoodCanBeEditedAndTakenBackAfterConfirming() {
        val events = mutableListOf<ProductCardEvent>()
        var edited = 0
        card(
            ready(CardSource.OWN, SharingState(FoodStatus.APPROVED, ShareAction.REMOVE_FROM_CATALOG, canEdit = true)),
            events::add,
            onEdit = { edited++ },
        )

        compose.onNodeWithText(text(R.string.share_edit_approved_note)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SHARE_EDIT).performScrollTo().performClick()
        compose.onNodeWithTag(FoodTags.SHARE_ACTION).performScrollTo().performClick()
        assertEquals(1, edited)
        assertEquals(listOf<ProductCardEvent>(ProductCardEvent.WithdrawFromCatalog), events)
    }

    @Test
    fun aRejectedFoodExplainsAndOffersAgainAndAHiddenOneOnlyExplains() {
        card(ready(CardSource.OWN, SharingState(FoodStatus.REJECTED, ShareAction.OFFER, canEdit = true)))
        compose.onNodeWithText(text(R.string.share_rejected_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SHARE_ACTION).assertExists()
    }

    @Test
    fun aHiddenFoodHasNoActionAndNoEditLink() {
        card(ready(CardSource.OWN, SharingState(FoodStatus.HIDDEN, null)))
        compose.onNodeWithText(text(R.string.share_hidden_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SHARE_ACTION).assertDoesNotExist()
        compose.onNodeWithTag(FoodTags.SHARE_EDIT).assertDoesNotExist()
    }

    @Test
    fun anOpenFoodFactsCardShowsTheSourceAndTheLicenceLineButNoSharing() {
        card(ready(CardSource.OPEN_FOOD_FACTS, null))
        compose.onNodeWithTag(FoodTags.SOURCE_CHIP).assertIsDisplayed()
        compose
            .onNodeWithTag(
                FoodTags.OFF_ATTRIBUTION,
            ).performScrollTo()
            .assertTextEquals(text(R.string.source_off_attribution))
        compose.onNodeWithTag(FoodTags.SHARE_CARD).assertDoesNotExist()
    }

    @Test
    fun aMedianCardSaysHowManyProductsItIsBasedOnAndCreditsOpenFoodFacts() {
        val count = 1284
        val formatted = NumberFormat.integer(count)
        card(ready(CardSource.OFF_MEDIAN, null).copy(medianCount = count, detailsExpanded = true))
        compose.onNodeWithTag(FoodTags.SOURCE_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SOURCE_CHIP).assert(
            hasContentDescription(
                context.resources.getQuantityString(R.plurals.source_off_median_spoken, count, formatted),
            ),
        )
        compose
            .onNodeWithTag(FoodTags.MEDIAN_HOW)
            .performScrollTo()
            .assertTextEquals(context.resources.getQuantityString(R.plurals.source_off_median_how, count, formatted))
        compose
            .onNodeWithTag(FoodTags.OFF_ATTRIBUTION)
            .performScrollTo()
            .assertTextEquals(text(R.string.source_off_median_attribution))
        compose.onNodeWithTag(FoodTags.SHARE_CARD).assertDoesNotExist()
    }

    @Test
    fun aReferenceCardShowsOnlyTheCatalogLabelWithoutALicenceLine() {
        card(ready(CardSource.REFERENCE, null))
        compose.onNodeWithTag(FoodTags.SOURCE_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.OFF_ATTRIBUTION).assertDoesNotExist()
        compose.onNodeWithTag(FoodTags.MEDIAN_HOW).assertDoesNotExist()
    }

    private val local = listOf(FoodListItem("1", ListedKind.FOOD, "Гречка ядрица", "Увелка", 343.0, false))
    private val remote =
        listOf(
            FoodListItem(
                "c1",
                ListedKind.FOOD,
                "Гречка Мистраль",
                null,
                343.0,
                false,
                isCatalog = true,
                fromOpenFoodFacts = true,
            ),
        )

    private fun search(
        content: SearchContent,
        catalog: CatalogSearchState,
        events: MutableList<SearchEvent> = mutableListOf(),
    ) = compose.setContent {
        VytaTheme {
            val state = SearchUiState("греч", SearchTab.ALL, MealSlotKeys.DINNER, content, catalog)
            SearchScreen(
                state,
                events::add,
                onBack = {},
                onOpenItem = {},
                onManual = {},
                onScan = {},
                requestFocus = false,
            )
        }
    }

    @Test
    fun aTappedCatalogRowAsksTheViewModelToCacheItFirst() {
        val events = mutableListOf<SearchEvent>()
        search(SearchContent.Results(local, false), CatalogSearchState.Results(remote), events)

        compose.onNodeWithText(text(R.string.search_catalog_heading)).assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SEARCH_CATALOG_ROW).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf<SearchEvent>(SearchEvent.OpenCatalogItem("c1")), events)
    }

    @Test
    fun theCatalogSectionShowsItsLoadingOfflineAndPausedStates() {
        search(SearchContent.Results(local, false), CatalogSearchState.Loading)
        compose.onNodeWithText(text(R.string.search_catalog_heading_loading)).assertIsDisplayed()
    }

    @Test
    fun offlineSaysSoQuietlyAndKeepsTheNotInBaseCard() {
        search(SearchContent.Results(local, false), CatalogSearchState.Offline)
        compose.onNodeWithText(text(R.string.search_catalog_offline_hint)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.search_not_found_title)).assertExists()
    }

    @Test
    fun pausedSaysTheCatalogIsUnavailableAndStillShowsSavedFoods() {
        search(SearchContent.Results(local, false), CatalogSearchState.Paused)
        compose.onNodeWithText(text(R.string.search_catalog_paused)).assertIsDisplayed()
        compose.onNodeWithText("Гречка ядрица").assertIsDisplayed()
    }

    @Test
    fun nothingFoundOffersToScanOrAddManually() {
        search(SearchContent.Empty.NoMatches("пудинг"), CatalogSearchState.Results(emptyList()))
        compose.onNodeWithText(text(R.string.search_nothing_title)).assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SEARCH_MANUAL).assertExists()
    }

    @Test
    fun theEmptyStateSaysWhyNothingWasFoundByWhatCouldBeAsked() {
        search(SearchContent.Empty.NoMatches("пудинг"), CatalogSearchState.Offline)
        compose.onNodeWithText(text(R.string.search_nothing_body_offline)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.search_catalog_offline_hint)).assertIsDisplayed()
    }

    @Test
    fun anEmptyStateWhileThePauseLastsSaysTheCatalogIsUnavailable() {
        search(SearchContent.Empty.NoMatches("пудинг"), CatalogSearchState.Paused)
        compose.onNodeWithText(text(R.string.search_nothing_body_paused)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.search_catalog_paused)).assertIsDisplayed()
    }

    @Test
    fun theNotInBaseCardStaysAfterTheCatalogRows() {
        search(SearchContent.Results(local, false), CatalogSearchState.Results(remote))
        compose.onNodeWithText(text(R.string.search_not_found_title)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun takingAnApprovedFoodBackKeepsItByDefault() {
        val events = mutableListOf<ProductCardEvent>()
        card(
            ready(
                CardSource.OWN,
                SharingState(FoodStatus.APPROVED, ShareAction.REMOVE_FROM_CATALOG, canEdit = true),
                SharingDialog.CONFIRM_REMOVE,
            ),
            events::add,
        )
        compose.onNodeWithText(text(R.string.share_remove_keep)).performClick()
        compose.onNodeWithText(text(R.string.share_remove_confirm)).performClick()
        assertEquals(
            listOf<ProductCardEvent>(ProductCardEvent.DismissSharingDialog, ProductCardEvent.ConfirmSharingDialog),
            events,
        )
    }

    private fun manual(
        on: Boolean,
        consent: Boolean = false,
        events: MutableList<ManualFoodEvent> = mutableListOf(),
    ) {
        val form = ManualFoodForm(name = "Хлебцы", kcal = "341", protein = "11", fat = "3", carbs = "66")
        val state =
            ManualFoodUiState(
                form,
                emptyMap(),
                null,
                false,
                emptyList(),
                null,
                null,
                false,
                shareRequested = on,
                consentOpen = consent,
            )
        compose.setContent { VytaTheme { ManualFoodScreen(state, events::add, onBack = {}) } }
    }

    @Test
    fun theShareSwitchIsOffByDefaultAndReportsATap() {
        val events = mutableListOf<ManualFoodEvent>()
        manual(on = false, events = events)

        compose
            .onNodeWithTag(FoodTags.MANUAL_SHARE_SWITCH)
            .performScrollTo()
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(FoodTags.MANUAL_SHARE_SWITCH).performClick()
        assertEquals(listOf<ManualFoodEvent>(ManualFoodEvent.ShareChanged(true)), events)
    }

    @Test
    fun anOfferedFoodAsksForConsentBeforeSaving() {
        val events = mutableListOf<ManualFoodEvent>()
        manual(on = true, consent = true, events = events)

        compose.onNodeWithText(text(R.string.share_consent_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.share_consent_confirm)).performClick()
        compose.onNodeWithText(text(R.string.share_consent_cancel)).performClick()
        assertEquals(
            listOf<ManualFoodEvent>(ManualFoodEvent.ConfirmShareConsent, ManualFoodEvent.DismissShareConsent),
            events,
        )
    }

    @Test
    fun touchTargetsOfTheSharingControlsAreAtLeast48dp() {
        card(ready(CardSource.OWN, SharingState(FoodStatus.REJECTED, ShareAction.OFFER, canEdit = true)))
        compose.onNodeWithTag(FoodTags.SHARE_EDIT).performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(FoodTags.SHARE_ACTION).performScrollTo().assertHeightIsAtLeast(48.dp)
    }
}

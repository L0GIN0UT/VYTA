package app.vyta.ui.scanner

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SlotOption
import app.vyta.shared.presentation.scanner.ManualCodeError
import app.vyta.shared.presentation.scanner.ManualCodeState
import app.vyta.shared.presentation.scanner.ScanContext
import app.vyta.shared.presentation.scanner.ScannerEvent
import app.vyta.shared.presentation.scanner.ScannerSheet
import app.vyta.shared.presentation.scanner.ScannerUiState
import app.vyta.shared.scanner.CameraAccess
import app.vyta.ui.food.FoodTags
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val PER100 = Nutrients(66.0, 7.0, 2.0, 5.0)

internal fun foundCard(source: CardSource? = CardSource.VYTA_CATALOG) =
    ProductCardUiState.Ready(
        name = "Йогурт греческий 2%",
        brand = "Простоквашино",
        per100 = PER100,
        isFavorite = false,
        canFavorite = true,
        units = emptyList(),
        selectedUnitId = null,
        quantity = 125.0,
        quantityStep = 10.0,
        quantityMin = 1.0,
        quantityMax = 5000.0,
        preview = PortionPreview.of(PER100, Portion.Grams(125.0), null),
        slots =
            listOf(
                SlotOption(MealSlotKeys.BREAKFAST, "Завтрак"),
                SlotOption(MealSlotKeys.LUNCH, "Обед"),
                SlotOption(MealSlotKeys.DINNER, "Ужин"),
                SlotOption(MealSlotKeys.SNACK, "Перекус"),
            ),
        slotKey = MealSlotKeys.SNACK,
        remainingAfterKcal = null,
        detailsExpanded = false,
        saving = false,
        error = null,
        source = source,
    )

/** The scanner's states, driven through the stateless screen: nodes are found by tag, never by Russian text. */
@RunWith(RobolectricTestRunner::class)
class ScannerScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<ScannerEvent>()
    private var closed = 0
    private var torch = 0
    private var allowed = 0
    private var settings = 0

    private fun show(state: ScannerUiState, torchUi: TorchUi = TorchUi()) {
        compose.setContent {
            VytaTheme {
                ScannerScreen(
                    state = state,
                    torch = torchUi,
                    onEvent = { events += it },
                    actions =
                        ScannerActions(
                            onClose = { closed++ },
                            onTorch = { torch++ },
                            onAllowCamera = { allowed++ },
                            onOpenSettings = { settings++ },
                            onViewfinder = {},
                        ),
                )
            }
        }
    }

    private fun granted(sheet: ScannerSheet = ScannerSheet.None, offline: Boolean = false) =
        ScannerUiState(access = CameraAccess.GRANTED, sheet = sheet, offline = offline, analyzing = true)

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()

    /** A button inside a sheet, which scrolls: it may be below the fold of the small test screen. */
    private fun tapInSheet(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private fun assertShown(tag: String) = compose.onNodeWithTag(tag).assertExists()

    private fun assertAbsent(tag: String) = compose.onAllNodesWithTag(tag).assertCountEquals(0)

    // ---- camera screen ----

    @Test
    fun theCameraScreenShowsTheViewfinderAndManualEntryAndNoTorchWithoutAFlash() {
        show(granted())

        assertShown(ScannerTags.VIEWFINDER)
        assertShown(ScannerTags.MANUAL_BUTTON)
        assertShown(ScannerTags.CLOSE)
        assertAbsent(ScannerTags.TORCH)
        assertAbsent(ScannerTags.OFFLINE)
    }

    @Test
    fun theTorchAppearsOnlyWithAFlashAndTogglesFromTheButton() {
        show(granted(), TorchUi(available = true))

        tap(ScannerTags.TORCH)

        assertEquals(1, torch)
    }

    @Test
    fun theOfflineStripShowsWhenThereIsNoNetwork() {
        show(granted(offline = true))
        assertShown(ScannerTags.OFFLINE)
    }

    @Test
    fun closeAndManualEntryReportTheirActions() {
        show(granted())

        tap(ScannerTags.CLOSE)
        tap(ScannerTags.MANUAL_BUTTON)

        assertEquals(1, closed)
        assertEquals(listOf<ScannerEvent>(ScannerEvent.OpenManualCode), events)
    }

    // ---- permission and camera states ----

    @Test
    fun aRefusalThatCanBeAskedAgainExplainsAndAllowsOrTypesTheCode() {
        show(ScannerUiState(access = CameraAccess.DENIED))
        assertShown(ScannerTags.STATUS_PERMISSION)

        tap(ScannerTags.STATUS_PRIMARY)
        tap(ScannerTags.STATUS_MANUAL)

        assertEquals(1, allowed)
        assertEquals(listOf<ScannerEvent>(ScannerEvent.OpenManualCode), events)
    }

    @Test
    fun aRefusalForGoodSendsToTheAppSettings() {
        show(ScannerUiState(access = CameraAccess.PERMANENTLY_DENIED))
        assertShown(ScannerTags.STATUS_SETTINGS)

        tap(ScannerTags.STATUS_PRIMARY)

        assertEquals(1, settings)
        assertEquals(0, allowed)
    }

    @Test
    fun withoutACameraOnlyManualEntryIsOffered() {
        show(ScannerUiState(access = CameraAccess.NO_CAMERA))
        assertShown(ScannerTags.STATUS_NO_CAMERA)
        assertAbsent(ScannerTags.STATUS_MANUAL)

        tap(ScannerTags.STATUS_PRIMARY)

        assertEquals(listOf<ScannerEvent>(ScannerEvent.OpenManualCode), events)
    }

    @Test
    fun aCameraErrorOffersRetryAndManualEntry() {
        show(granted().copy(cameraError = true))
        assertShown(ScannerTags.STATUS_CAMERA_ERROR)

        tap(ScannerTags.STATUS_PRIMARY)
        tap(ScannerTags.STATUS_MANUAL)

        assertEquals(listOf(ScannerEvent.RetryCamera, ScannerEvent.OpenManualCode), events)
    }

    // ---- sheets ----

    @Test
    fun anOwnFoundProductHasNoSourceLine() {
        show(granted(ScannerSheet.Found("4607012345677", foundCard(CardSource.OWN))))
        assertShown(ScannerTags.SHEET_FOUND)
        compose.onAllNodesWithTag(FoodTags.SOURCE_LINE, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun aFoundProductShowsItsCardAndRecordsOrOpensItsDetailsInPlace() {
        show(granted(ScannerSheet.Found("4607012345677", foundCard())))
        assertShown(ScannerTags.SHEET_FOUND)
        assertShown(FoodTags.SOURCE_LINE)

        tap(FoodTags.PRODUCT_RECORD)
        tapInSheet(FoodTags.PRODUCT_DETAILS)

        assertEquals(
            listOf<ScannerEvent>(
                ScannerEvent.Card(ProductCardEvent.Save),
                ScannerEvent.Card(ProductCardEvent.ToggleDetails),
            ),
            events,
        )
    }

    @Test
    fun notFoundOffersManualEntryAndScanningOnAndNothingElse() {
        show(granted(ScannerSheet.NotFound("4607098765437")))
        assertShown(ScannerTags.SHEET_NOT_FOUND)

        tapInSheet(ScannerTags.SHEET_PRIMARY)
        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(listOf(ScannerEvent.EnterFoodManually, ScannerEvent.DismissSheet), events)
    }

    @Test
    fun lookingCanBeCancelled() {
        show(granted(ScannerSheet.Looking("4607098765437")))
        assertShown(ScannerTags.SHEET_LOOKING)
        assertAbsent(ScannerTags.SHEET_PRIMARY)

        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(listOf<ScannerEvent>(ScannerEvent.CancelLookup), events)
    }

    @Test
    fun needsReviewOpensTheFormAndDeferredKeepsScanningPrimary() {
        show(granted(ScannerSheet.NeedsReview("4607098765437")))
        assertShown(ScannerTags.SHEET_REVIEW)
        tapInSheet(ScannerTags.SHEET_PRIMARY)
        assertEquals(listOf<ScannerEvent>(ScannerEvent.EnterFoodManually), events)
    }

    @Test
    fun deferredLeadsWithScanningNextAndOffersManualEntry() {
        show(granted(ScannerSheet.Deferred("4607098765437", DeferReason.OFFLINE)))
        assertShown(ScannerTags.SHEET_DEFERRED)

        tapInSheet(ScannerTags.SHEET_PRIMARY)
        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(listOf(ScannerEvent.DismissSheet, ScannerEvent.EnterFoodManually), events)
    }

    @Test
    fun aDeferredCodeNamesTheMealAndDayItWasScannedFor() {
        val day = LocalDate(2026, 11, 29)
        show(
            granted(ScannerSheet.Deferred("4607098765437", DeferReason.OFFLINE))
                .copy(context = ScanContext("Перекус", day, day)),
        )
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val expected =
            resources.getString(
                R.string.search_context_chip,
                "Перекус",
                resources.getString(R.string.search_context_today_short),
            )

        compose.onNodeWithText(expected).assertExists()
    }

    @Test
    fun anOwnFoodNotYetSyncedOnlyOffersScanningOn() {
        show(granted(ScannerSheet.Deferred("4607098765437", DeferReason.OWN_FOOD)))
        assertShown(ScannerTags.SHEET_DEFERRED)
        assertAbsent(ScannerTags.SHEET_SECONDARY)

        tapInSheet(ScannerTags.SHEET_PRIMARY)

        assertEquals(listOf<ScannerEvent>(ScannerEvent.DismissSheet), events)
    }

    @Test
    fun aCodeThatIsNoProductScansAgainOrTypesTheCode() {
        show(granted(ScannerSheet.NotAProduct))
        assertShown(ScannerTags.SHEET_NOT_PRODUCT)

        tapInSheet(ScannerTags.SHEET_PRIMARY)
        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(
            listOf(ScannerEvent.DismissSheet, ScannerEvent.DismissSheet, ScannerEvent.OpenManualCode),
            events,
        )
    }

    @Test
    fun rateLimitedKeepsRetryOffUntilTheCountdownEnds() {
        show(granted(ScannerSheet.RateLimited("4607098765437", secondsLeft = 30)))
        assertShown(ScannerTags.SHEET_RATE_LIMITED)
        compose.onNodeWithTag(ScannerTags.SHEET_SECONDARY).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun rateLimitedRetriesOnceTheCountdownEnded() {
        show(granted(ScannerSheet.RateLimited("4607098765437", secondsLeft = 0)))
        compose.onNodeWithTag(ScannerTags.SHEET_SECONDARY).performScrollTo().assertIsEnabled()

        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(listOf<ScannerEvent>(ScannerEvent.RetryLookup), events)
    }

    @Test
    fun aFailedLookupOffersRetryAndManualEntry() {
        show(granted(ScannerSheet.Failed("4607098765437")))
        assertShown(ScannerTags.SHEET_FAILED)

        tapInSheet(ScannerTags.SHEET_PRIMARY)
        tapInSheet(ScannerTags.SHEET_SECONDARY)

        assertEquals(listOf(ScannerEvent.RetryLookup, ScannerEvent.EnterFoodManually), events)
    }

    // ---- manual code ----

    @Test
    fun theManualCodeScreenReplacesTheCameraAndFindsOnlyAValidCode() {
        show(granted().copy(manual = ManualCodeState("4607098765437")))
        assertShown(ScannerTags.MANUAL_SCREEN)
        assertAbsent(ScannerTags.VIEWFINDER)
        compose.onNodeWithTag(ScannerTags.MANUAL_FIND).assertIsEnabled()

        tap(ScannerTags.MANUAL_FIND)

        assertEquals(listOf<ScannerEvent>(ScannerEvent.SubmitManualCode), events)
    }

    @Test
    fun aCodeWithAnErrorCannotBeFound() {
        show(granted().copy(manual = ManualCodeState("4607098765430", ManualCodeError.CHECKSUM)))

        compose.onNodeWithTag(ScannerTags.MANUAL_FIND).assertIsNotEnabled()
        assertTrue(events.isEmpty())
    }

    @Test
    fun countdownIsPrintedAsMinutesAndPaddedSeconds() {
        assertEquals("0:30", countdownText(30))
        assertEquals("1:05", countdownText(65))
        assertEquals("0:00", countdownText(-3))
    }
}

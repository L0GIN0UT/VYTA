@file:Suppress("TooManyFunctions", "MagicNumber") // one preview per state of the scanner, with sample numbers

package app.vyta.ui.scanner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SlotOption
import app.vyta.shared.presentation.scanner.ManualCodeError
import app.vyta.shared.presentation.scanner.ManualCodeState
import app.vyta.shared.presentation.scanner.ScannerSheet
import app.vyta.shared.presentation.scanner.ScannerUiState
import app.vyta.shared.scanner.CameraAccess
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaDarkColors
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaTheme

private const val PREVIEW_CODE = "4607098765437"

/** The mockups are 390 x 844: previews show the screen at that height. */
private val PHONE_HEIGHT = 844.dp
private val PreviewPer100 = Nutrients(66.0, 7.0, 2.0, 5.0)

private fun previewCard(source: CardSource = CardSource.VYTA_CATALOG) =
    ProductCardUiState.Ready(
        name = "Йогурт греческий 2%",
        brand = "Простоквашино",
        per100 = PreviewPer100,
        isFavorite = false,
        canFavorite = true,
        units = emptyList(),
        selectedUnitId = null,
        quantity = 125.0,
        quantityStep = 10.0,
        quantityMin = 1.0,
        quantityMax = 5000.0,
        preview = PortionPreview.of(PreviewPer100, Portion.Grams(125.0), null),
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

private fun granted(sheet: ScannerSheet = ScannerSheet.None, offline: Boolean = false) =
    ScannerUiState(access = CameraAccess.GRANTED, sheet = sheet, offline = offline, analyzing = true)

@Composable
private fun Screen(state: ScannerUiState, torch: TorchUi = TorchUi()) {
    VytaTheme {
        Box(Modifier.fillMaxWidth().height(PHONE_HEIGHT)) {
            ScannerScreen(state, torch, onEvent = {}, actions = ScannerActions.None)
        }
    }
}

/** A sheet shown inline over the dark camera, as it appears on the device. */
@Composable
private fun SheetOverCamera(sheet: ScannerSheet) {
    VytaTheme {
        val colors = VytaTheme.colors
        Box(
            Modifier.fillMaxWidth().height(PHONE_HEIGHT).background(VytaDarkColors.bg),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(if (colors.isDark) colors.surf2 else colors.surf, VytaShapes.SheetTop),
            ) {
                ScannerSheetContent(sheet, onEvent = {})
            }
        }
    }
}

@VytaPreviews
@Composable
private fun ScannerCameraPreview() = Screen(granted(), TorchUi(available = true))

@VytaPreviews
@Composable
private fun ScannerOfflinePreview() = Screen(granted(offline = true))

@VytaPreviews
@Composable
private fun ScannerFoundPreview() = SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard()))

@VytaPreviews
@Composable
private fun ScannerFoundOwnPreview() = SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard(CardSource.OWN)))

@VytaPreviews
@Composable
private fun ScannerFoundOffPreview() =
    SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard(CardSource.OPEN_FOOD_FACTS)))

@VytaPreviews
@Composable
private fun ScannerNotFoundPreview() = SheetOverCamera(ScannerSheet.NotFound(PREVIEW_CODE))

@VytaPreviews
@Composable
private fun ScannerLookingPreview() = SheetOverCamera(ScannerSheet.Looking(PREVIEW_CODE))

@VytaPreviews
@Composable
private fun ScannerNeedsReviewPreview() = SheetOverCamera(ScannerSheet.NeedsReview(PREVIEW_CODE))

@VytaPreviews
@Composable
private fun ScannerDeferredPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.OFFLINE))

@VytaPreviews
@Composable
private fun ScannerDeferredSoonPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.RETRY_SOON))

@VytaPreviews
@Composable
private fun ScannerDeferredOwnPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.OWN_FOOD))

@VytaPreviews
@Composable
private fun ScannerNotAProductPreview() = SheetOverCamera(ScannerSheet.NotAProduct)

@VytaPreviews
@Composable
private fun ScannerRateLimitedPreview() = SheetOverCamera(ScannerSheet.RateLimited(PREVIEW_CODE, secondsLeft = 30))

@VytaPreviews
@Composable
private fun ScannerFailedPreview() = SheetOverCamera(ScannerSheet.Failed(PREVIEW_CODE))

@VytaPreviews
@Composable
private fun ScannerPermissionPreview() = Screen(ScannerUiState(access = CameraAccess.DENIED))

@VytaPreviews
@Composable
private fun ScannerPermissionSettingsPreview() = Screen(ScannerUiState(access = CameraAccess.PERMANENTLY_DENIED))

@VytaPreviews
@Composable
private fun ScannerNoCameraPreview() = Screen(ScannerUiState(access = CameraAccess.NO_CAMERA))

@VytaPreviews
@Composable
private fun ScannerCameraErrorPreview() = Screen(granted().copy(cameraError = true))

@VytaPreviews
@Composable
private fun ScannerManualCodePreview() = Screen(granted().copy(manual = ManualCodeState(PREVIEW_CODE)))

@VytaPreviews
@Composable
private fun ScannerManualCodeLengthPreview() =
    Screen(granted().copy(manual = ManualCodeState("46070987654", ManualCodeError.LENGTH)))

@VytaPreviews
@Composable
private fun ScannerManualCodeChecksumPreview() =
    Screen(granted().copy(manual = ManualCodeState("4607098765430", ManualCodeError.CHECKSUM)))

@file:Suppress("TooManyFunctions", "MagicNumber") // one preview per state of the scanner, with sample numbers

package app.vyta.ui.scanner

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import kotlinx.datetime.LocalDate
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.FoodUnit
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.food.SlotOption
import app.vyta.shared.presentation.food.UnitOption
import app.vyta.shared.presentation.scanner.ManualCodeError
import app.vyta.shared.presentation.scanner.ManualCodeState
import app.vyta.shared.presentation.scanner.ScanContext
import app.vyta.shared.presentation.scanner.ScannerSheet
import app.vyta.shared.presentation.scanner.ScannerUiState
import app.vyta.shared.scanner.CameraAccess
import app.vyta.ui.preview.PhonePreviews
import app.vyta.ui.theme.VytaDarkColors
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaTheme

private const val PREVIEW_CODE = "4607098765437"

private const val PHONE_WIDTH_DP = 390
private const val PHONE_HEIGHT_DP = 844
private const val SHORT_HEIGHT_DP = 470
private const val LARGE_FONT_SCALE = 2f

/** Light, dark and 200 % font at the mockups' size (390 x 844): the scanner is a full screen, so its height matters. */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP, heightDp = PHONE_HEIGHT_DP)
@Preview(name = "Dark", widthDp = PHONE_WIDTH_DP, heightDp = PHONE_HEIGHT_DP, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, heightDp = PHONE_HEIGHT_DP, fontScale = LARGE_FONT_SCALE)
annotation class ScannerPreviews

private val PreviewPer100 = Nutrients(66.0, 7.0, 2.0, 5.0)

private fun previewCard(
    source: CardSource = CardSource.VYTA_CATALOG,
    name: String = "Йогурт греческий 2%",
    detailsExpanded: Boolean = false,
    withUnits: Boolean = false,
    remaining: Int? = null,
) = previewCardOf(source, name, detailsExpanded, if (withUnits) PreviewCup else null, remaining)

private val PreviewCup = FoodUnit("cup", "f", "стаканчик", 125.0)

private fun previewCardOf(
    source: CardSource,
    name: String,
    detailsExpanded: Boolean,
    unit: FoodUnit?,
    remaining: Int?,
) = ProductCardUiState.Ready(
    name = name,
    brand = "Простоквашино",
    per100 = PreviewPer100,
    isFavorite = false,
    canFavorite = true,
    units = listOfNotNull(unit).map { UnitOption(it.id, it.name, it.grams) },
    selectedUnitId = unit?.id,
    quantity = if (unit == null) 125.0 else 2.0,
    quantityStep = if (unit == null) 10.0 else 0.5,
    quantityMin = 1.0,
    quantityMax = 5000.0,
    preview =
        PortionPreview.of(
            PreviewPer100,
            if (unit ==
                null
            ) {
                Portion.Grams(125.0)
            } else {
                Portion.OfUnit(unit.id, 2.0)
            },
            unit,
        ),
    slots =
        listOf(
            SlotOption(MealSlotKeys.BREAKFAST, "Завтрак"),
            SlotOption(MealSlotKeys.LUNCH, "Обед"),
            SlotOption(MealSlotKeys.DINNER, "Ужин"),
            SlotOption(MealSlotKeys.SNACK, "Перекус"),
        ),
    slotKey = MealSlotKeys.SNACK,
    remainingAfterKcal = remaining,
    detailsExpanded = detailsExpanded,
    saving = false,
    error = null,
    source = source,
    gtin = PREVIEW_CODE,
)

private fun granted(sheet: ScannerSheet = ScannerSheet.None, offline: Boolean = false) =
    ScannerUiState(access = CameraAccess.GRANTED, sheet = sheet, offline = offline, analyzing = true)

@Composable
private fun Screen(state: ScannerUiState, torch: TorchUi = TorchUi()) {
    VytaTheme {
        Box(Modifier.fillMaxSize()) {
            ScannerScreen(state, torch, onEvent = {}, actions = ScannerActions.None)
        }
    }
}

/** A sheet shown inline over the dark camera, as it appears on the device. */
@Composable
private fun SheetOverCamera(sheet: ScannerSheet, context: ScanContext? = PREVIEW_CONTEXT) {
    VytaTheme {
        val colors = VytaTheme.colors
        Box(
            Modifier.fillMaxSize().background(VytaDarkColors.bg),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(if (colors.isDark) colors.surf2 else colors.surf, VytaShapes.SheetTop),
            ) {
                ScannerSheetContent(sheet, onEvent = {}, context = context)
            }
        }
    }
}

private val PREVIEW_CONTEXT = ScanContext("Перекус", LocalDate(2026, 11, 29), LocalDate(2026, 11, 29))

@ScannerPreviews
@Composable
private fun ScannerCameraPreview() = Screen(granted(), TorchUi(available = true))

@ScannerPreviews
@Composable
private fun ScannerTorchOnPreview() = Screen(granted(), TorchUi(available = true, on = true))

/** A short screen (a small phone or split screen): the found sheet takes most of it and still scrolls. */
@Preview(name = "Short screen", widthDp = PHONE_WIDTH_DP, heightDp = SHORT_HEIGHT_DP)
@Composable
private fun ScannerFoundShortPreview() = SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard()))

@ScannerPreviews
@Composable
private fun ScannerOfflinePreview() = Screen(granted(offline = true))

@ScannerPreviews
@Composable
private fun ScannerFoundPreview() = SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard()))

@PhonePreviews
@Composable
private fun ScannerFoundOpenPhonePreview() =
    SheetOverCamera(
        ScannerSheet.Found(
            PREVIEW_CODE,
            previewCard(
                CardSource.OPEN_FOOD_FACTS,
                name = "Йогурт греческий натуральный жирностью 2% без добавок и сахара, стаканчик с крышкой",
                detailsExpanded = true,
                withUnits = true,
                remaining = 1418,
            ),
        ),
    )

@PhonePreviews
@Composable
private fun ScannerFoundClosedPhonePreview() =
    SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard(CardSource.OWN, remaining = -90)))

@ScannerPreviews
@Composable
private fun ScannerFoundOwnPreview() = SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard(CardSource.OWN)))

@ScannerPreviews
@Composable
private fun ScannerFoundOffPreview() =
    SheetOverCamera(ScannerSheet.Found(PREVIEW_CODE, previewCard(CardSource.OPEN_FOOD_FACTS)))

@ScannerPreviews
@Composable
private fun ScannerNotFoundPreview() = SheetOverCamera(ScannerSheet.NotFound(PREVIEW_CODE))

@ScannerPreviews
@Composable
private fun ScannerLookingPreview() = SheetOverCamera(ScannerSheet.Looking(PREVIEW_CODE))

@ScannerPreviews
@Composable
private fun ScannerNeedsReviewPreview() = SheetOverCamera(ScannerSheet.NeedsReview(PREVIEW_CODE))

@ScannerPreviews
@Composable
private fun ScannerDeferredPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.OFFLINE))

@ScannerPreviews
@Composable
private fun ScannerDeferredSoonPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.RETRY_SOON))

@ScannerPreviews
@Composable
private fun ScannerDeferredOwnPreview() = SheetOverCamera(ScannerSheet.Deferred(PREVIEW_CODE, DeferReason.OWN_FOOD))

@ScannerPreviews
@Composable
private fun ScannerNotAProductPreview() = SheetOverCamera(ScannerSheet.NotAProduct)

@ScannerPreviews
@Composable
private fun ScannerRateLimitedPreview() = SheetOverCamera(ScannerSheet.RateLimited(PREVIEW_CODE, secondsLeft = 30))

@ScannerPreviews
@Composable
private fun ScannerFailedPreview() = SheetOverCamera(ScannerSheet.Failed(PREVIEW_CODE))

@ScannerPreviews
@Composable
private fun ScannerPermissionPreview() = Screen(ScannerUiState(access = CameraAccess.DENIED))

@ScannerPreviews
@Composable
private fun ScannerPermissionSettingsPreview() = Screen(ScannerUiState(access = CameraAccess.PERMANENTLY_DENIED))

@ScannerPreviews
@Composable
private fun ScannerNoCameraPreview() = Screen(ScannerUiState(access = CameraAccess.NO_CAMERA))

@ScannerPreviews
@Composable
private fun ScannerCameraErrorPreview() = Screen(granted().copy(cameraError = true))

@ScannerPreviews
@Composable
private fun ScannerManualCodePreview() = Screen(granted().copy(manual = ManualCodeState(PREVIEW_CODE)))

@ScannerPreviews
@Composable
private fun ScannerManualCodeLengthPreview() =
    Screen(granted().copy(manual = ManualCodeState("46070987654", ManualCodeError.LENGTH)))

@ScannerPreviews
@Composable
private fun ScannerManualCodeChecksumPreview() =
    Screen(granted().copy(manual = ManualCodeState("4607098765430", ManualCodeError.CHECKSUM)))

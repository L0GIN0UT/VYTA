package app.vyta.ui.food

import androidx.compose.runtime.Composable
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.FieldError
import app.vyta.shared.presentation.food.KcalMismatchPrompt
import app.vyta.shared.presentation.food.LoggingDay
import app.vyta.shared.presentation.food.ManualFoodField
import app.vyta.shared.presentation.food.ManualFoodForm
import app.vyta.shared.presentation.food.ManualUnit
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.presentation.food.ShareAction
import app.vyta.shared.presentation.food.SharingState
import app.vyta.shared.presentation.food.UnitOption
import app.vyta.ui.preview.PhonePreviews
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

// The worst cases of the food screens on the two phones that matter (360 x 840 and 412 x 915 dp) at 100, 130 and 200 %
// font: long names, five-digit totals, a past day, an own food, every message at once.

private val PastDay = LoggingDay(LocalDate(2026, 11, 28), -1)

@PhonePreviews
@Composable
private fun ProductCardOpenFoodFactsPhonePreview() {
    VytaTheme {
        ProductCardScreen(
            ready(
                quantity = 6.0,
                unit = UnitOption("spoon", "ст. л.", 17.0),
                gtin = "4600145001236",
                source = CardSource.OPEN_FOOD_FACTS,
            ),
            onEvent = {},
            onBack = {},
        )
    }
}

@PhonePreviews
@Composable
private fun ProductCardPastOwnPhonePreview() {
    VytaTheme {
        ProductCardScreen(
            ready(
                name = "Хлебцы гречневые цельнозерновые с семенами льна и подсолнечника",
                brand = "Хлебный дом «Левобережный»",
                quantity = 5.5,
                unit = UnitOption("pack", "упаковка", 800.0),
                remaining = -4200,
                error = ProductCardError.FAILED,
                source = CardSource.OWN,
                sharing = SharingState(FoodStatus.PRIVATE, ShareAction.OFFER),
                loggingDay = PastDay,
            ),
            onEvent = {},
            onBack = {},
        )
    }
}

@PhonePreviews
@Composable
private fun ProductCardCollapsedPhonePreview() {
    VytaTheme {
        ProductCardScreen(
            ready(detailsExpanded = false, units = emptyList(), source = CardSource.VYTA_CATALOG),
            onEvent = {},
            onBack = {},
        )
    }
}

@PhonePreviews
@Composable
private fun ManualFoodPhonePreview() {
    VytaTheme {
        ManualFoodScreen(
            manual(
                form = filled.copy(kcal = "280", gtin = "460709876"),
                errors = mapOf(ManualFoodField.GTIN to FieldError.GTIN_LENGTH),
                details = true,
                units = listOf(ManualUnit("ломтик", 30.0), ManualUnit("упаковка", 150.0)),
                mismatch = KcalMismatchPrompt(280.0, 349),
            ).copy(shareRequested = true),
            onEvent = {},
            onBack = {},
        )
    }
}

@PhonePreviews
@Composable
private fun ManualFoodReviewPhonePreview() {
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

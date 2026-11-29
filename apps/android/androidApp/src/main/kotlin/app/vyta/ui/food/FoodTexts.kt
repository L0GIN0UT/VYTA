package app.vyta.ui.food

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.FieldError
import app.vyta.shared.presentation.food.ManualFoodField
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.presentation.food.SlotOption
import kotlin.math.floor
import kotlin.math.roundToInt

private const val TINY_VALUE = 0.05

/** Whole numbers without a decimal part ("100"), others with one digit ("0,5"). */
fun formatQuantity(value: Double): String =
    if (value == floor(value)) NumberFormat.integer(value.roundToInt()) else NumberFormat.decimal(value, 1)

/** A nutrient amount with one decimal ("11,5"); a trace that would round to zero reads "<0,1". */
@Composable
fun formatAmount(value: Double): String =
    if (value > 0.0 && value < TINY_VALUE) stringResource(R.string.product_trace) else NumberFormat.decimal(value, 1)

/** The amount in grams with a non-breaking space before the unit ("10,3 г"). */
@Composable
fun formatGrams(value: Double): String = stringResource(R.string.product_amount_g, formatAmount(value))

fun formatKcal(value: Double): String = NumberFormat.integer(value.roundToInt())

fun Resources.fieldErrorText(field: ManualFoodField, error: FieldError): String = getString(fieldErrorRes(field, error))

@StringRes
@Suppress("CyclomaticComplexMethod") // a flat enum-to-string table
private fun fieldErrorRes(field: ManualFoodField, error: FieldError): Int =
    when (error) {
        FieldError.REQUIRED -> {
            when (field) {
                ManualFoodField.NAME -> R.string.manual_error_required_name
                ManualFoodField.UNIT_NAME, ManualFoodField.UNIT_GRAMS -> R.string.manual_error_required_unit
                else -> R.string.manual_error_required_number
            }
        }

        FieldError.NOT_A_NUMBER -> {
            R.string.manual_error_not_a_number
        }

        FieldError.TOO_LONG -> {
            R.string.manual_error_too_long
        }

        FieldError.INVALID_TEXT -> {
            R.string.manual_error_invalid_text
        }

        FieldError.GTIN_LENGTH -> {
            R.string.manual_error_gtin_length
        }

        FieldError.GTIN_CHECKSUM -> {
            R.string.manual_error_gtin_checksum
        }

        FieldError.KCAL_TOO_HIGH -> {
            R.string.manual_error_kcal_high
        }

        FieldError.OVER_100_G -> {
            R.string.manual_error_over_100
        }

        FieldError.SUGAR_ABOVE_CARBS -> {
            R.string.manual_error_sugar
        }

        FieldError.UNIT_TOO_HEAVY -> {
            R.string.manual_error_unit_heavy
        }

        FieldError.NOT_POSITIVE -> {
            R.string.manual_error_not_positive
        }

        FieldError.DUPLICATE_UNIT -> {
            R.string.manual_error_duplicate_unit
        }
    }

@StringRes
fun ProductCardError.textRes(): Int =
    when (this) {
        ProductCardError.INVALID_PORTION -> R.string.product_error_invalid
        ProductCardError.ITEM_GONE -> R.string.product_error_gone
        ProductCardError.FAILED -> R.string.product_error_failed
    }

/**
 * Text of the "log" button. The four default meals read naturally in the accusative ("в обед"); a meal the user
 * renamed or added gets the neutral "Записать: <название>" form instead of a wrongly declined word.
 */
@Composable
fun recordButtonText(slot: SlotOption?, kcal: String): String {
    val defaultName = DefaultMealSlot.defaults.firstOrNull { it.key == slot?.key }?.name
    val res =
        when {
            slot == null -> null
            slot.name != defaultName -> null
            slot.key == MealSlotKeys.BREAKFAST -> R.string.product_record_breakfast
            slot.key == MealSlotKeys.LUNCH -> R.string.product_record_lunch
            slot.key == MealSlotKeys.DINNER -> R.string.product_record_dinner
            slot.key == MealSlotKeys.SNACK -> R.string.product_record_snack
            else -> null
        }
    return when {
        res != null -> stringResource(res, kcal)
        slot != null -> stringResource(R.string.product_record_slot, slot.name, kcal)
        else -> stringResource(R.string.product_record_generic, kcal)
    }
}

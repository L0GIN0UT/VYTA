package app.vyta.shared.presentation.food

import app.vyta.shared.barcode.Gtin
import app.vyta.shared.food.Limits
import app.vyta.shared.food.Nutrients

private const val REQUIRED_VALUES = 4
private const val EAN8_DIGITS = 8
private const val EAN13_DIGITS = 13

private val plainNumber = Regex("""\d+(\.\d+)?|\.\d+""")

/**
 * A decimal typed by a person: "11,5", "11.5" and "1 200" are accepted; letters, signs and several separators
 * are not (null). A negative amount of food makes no sense, so a minus is rejected as not a number.
 */
fun parseDecimal(text: String): Double? {
    val cleaned = text.filterNot { it.isWhitespace() }.replace(',', '.')
    return if (plainNumber.matches(cleaned)) cleaned.toDoubleOrNull()?.takeIf { it.isFinite() } else null
}

internal data class ParsedForm(
    val per100: Nutrients?,
    val errors: Map<ManualFoodField, FieldError>,
)

/** Form-level checks that need no domain knowledge: required fields, numbers, lengths and the barcode. */
internal object FormParser {
    fun parse(form: ManualFoodForm): ParsedForm {
        val errors = mutableMapOf<ManualFoodField, FieldError>()
        textError(form.name, required = true)?.let { errors[ManualFoodField.NAME] = it }
        textError(form.brand, required = false)?.let { errors[ManualFoodField.BRAND] = it }
        gtinError(form.gtin.trim())?.let { errors[ManualFoodField.GTIN] = it }
        val kcal = number(form.kcal, ManualFoodField.KCAL, required = true, errors)
        val protein = number(form.protein, ManualFoodField.PROTEIN, required = true, errors)
        val fat = number(form.fat, ManualFoodField.FAT, required = true, errors)
        val carbs = number(form.carbs, ManualFoodField.CARBS, required = true, errors)
        val fiber = number(form.fiber, ManualFoodField.FIBER, required = false, errors)
        val sugar = number(form.sugar, ManualFoodField.SUGAR, required = false, errors)
        val salt = number(form.salt, ManualFoodField.SALT, required = false, errors)
        val per100 = if (errors.isEmpty()) nutrients(kcal, protein, fat, carbs, Triple(fiber, sugar, salt)) else null
        return ParsedForm(per100, errors)
    }

    @Suppress("MagicNumber") // destructuring the four required values
    private fun nutrients(
        kcal: Double?,
        protein: Double?,
        fat: Double?,
        carbs: Double?,
        optional: Triple<Double?, Double?, Double?>,
    ): Nutrients? {
        val required = listOfNotNull(kcal, protein, fat, carbs)
        return if (required.size == REQUIRED_VALUES) {
            Nutrients(
                required[0],
                required[1],
                required[2],
                required[3],
                optional.first,
                optional.second,
                optional.third,
            )
        } else {
            null
        }
    }

    private fun textError(text: String, required: Boolean): FieldError? =
        when {
            text.isBlank() -> FieldError.REQUIRED.takeIf { required }
            text.trim().length > Limits.MAX_NAME_LENGTH -> FieldError.TOO_LONG
            else -> null
        }

    private fun gtinError(gtin: String): FieldError? =
        when {
            gtin.isEmpty() -> null
            !Gtin.isDigits(gtin) || gtin.length !in setOf(EAN8_DIGITS, EAN13_DIGITS) -> FieldError.GTIN_LENGTH
            !Gtin.hasValidCheckDigit(gtin) -> FieldError.GTIN_CHECKSUM
            else -> null
        }

    private fun number(
        text: String,
        field: ManualFoodField,
        required: Boolean,
        errors: MutableMap<ManualFoodField, FieldError>,
    ): Double? {
        val value = parseDecimal(text)
        when {
            text.isBlank() -> if (required) errors[field] = FieldError.REQUIRED
            value == null -> errors[field] = FieldError.NOT_A_NUMBER
        }
        return value
    }
}

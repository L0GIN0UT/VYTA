package app.vyta.shared.presentation.food

import app.vyta.shared.barcode.EAN13_LENGTH
import app.vyta.shared.barcode.EAN8_LENGTH
import app.vyta.shared.barcode.GTIN14_LENGTH
import app.vyta.shared.barcode.Gtin
import app.vyta.shared.barcode.UPCA_LENGTH
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.codePointLength
import app.vyta.shared.common.hasForbiddenChars
import app.vyta.shared.food.Limits
import app.vyta.shared.food.NutrientPlausibility
import app.vyta.shared.food.Nutrients
import kotlin.math.roundToInt

// EAN-8, UPC-A, EAN-13 and GTIN-14: the forms a code is printed in (the server pads all of them to 14).
private val GTIN_LENGTHS = setOf(EAN8_LENGTH, UPCA_LENGTH, EAN13_LENGTH, GTIN14_LENGTH)

// A trailing separator ("5,") is accepted: it is what the field holds while the user is still typing.
private val plainNumber = Regex("""\d+(\.\d*)?|\.\d+""")

/**
 * A decimal typed by a person: "11,5", "11.5", "5," and "1 200" are accepted; letters, signs and several
 * separators are not (null). A negative amount of food makes no sense, so a minus is rejected as not a number.
 */
fun parseDecimal(text: String): Double? {
    val cleaned = text.filterNot { it.isWhitespace() }.replace(',', '.')
    return if (plainNumber.matches(cleaned)) cleaned.toDoubleOrNull()?.takeIf { it.isFinite() } else null
}

internal data class ParsedForm(
    val per100: Nutrients?,
    val errors: Map<ManualFoodField, FieldError>,
)

/** What a rejected save means for the form; field errors first, anything else is a form-level failure. */
internal data class SaveFailure(
    val errors: Map<ManualFoodField, FieldError>,
    val formError: FormError?,
)

/** The field and error for the name of a violated plausibility rule (see `NutrientPlausibility.violation`). */
internal fun plausibilityError(violation: String): Pair<ManualFoodField, FieldError>? =
    when (violation) {
        "kcal" -> ManualFoodField.KCAL to FieldError.KCAL_TOO_HIGH
        "protein" -> ManualFoodField.PROTEIN to FieldError.OVER_100_G
        "fat" -> ManualFoodField.FAT to FieldError.OVER_100_G
        "carbs" -> ManualFoodField.CARBS to FieldError.OVER_100_G
        "fiber" -> ManualFoodField.FIBER to FieldError.OVER_100_G
        "salt" -> ManualFoodField.SALT to FieldError.OVER_100_G
        "sugar" -> ManualFoodField.SUGAR to FieldError.SUGAR_ABOVE_CARBS
        else -> null
    }

/**
 * A rejection by the domain after the form passed its own checks: a rule only the domain knows (the server's
 * forbidden characters, say). The offending field gets the error when the domain names it.
 */
internal fun DomainError.toSaveFailure(): SaveFailure {
    val field = (this as? DomainError.Invalid)?.field
    if (field == "macros") return SaveFailure(emptyMap(), FormError.MACROS_EXCEED_WEIGHT)
    val fieldError =
        when (field) {
            "name" -> ManualFoodField.NAME to FieldError.INVALID_TEXT
            "brand" -> ManualFoodField.BRAND to FieldError.INVALID_TEXT
            "gtin" -> ManualFoodField.GTIN to FieldError.GTIN_LENGTH
            null -> null
            else -> plausibilityError(field)
        }
    return if (fieldError != null) {
        SaveFailure(mapOf(fieldError), null)
    } else {
        SaveFailure(emptyMap(), FormError.SAVE_FAILED)
    }
}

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
        val per100 =
            if (errors.isEmpty() && kcal != null && protein != null) {
                nutrients(kcal, protein, fat, carbs, Triple(fiber, sugar, salt))
            } else {
                null
            }
        return ParsedForm(per100, errors)
    }

    private fun nutrients(
        kcal: Double,
        protein: Double,
        fat: Double?,
        carbs: Double?,
        optional: Triple<Double?, Double?, Double?>,
    ): Nutrients? =
        if (fat == null || carbs == null) {
            null
        } else {
            Nutrients(kcal, protein, fat, carbs, optional.first, optional.second, optional.third)
        }

    /** Required: not blank; always: at most 200 code points and no forbidden characters (as the server counts). */
    fun textError(text: String, required: Boolean): FieldError? =
        when {
            text.isBlank() -> FieldError.REQUIRED.takeIf { required }
            text.trim().codePointLength() > Limits.MAX_NAME_LENGTH -> FieldError.TOO_LONG
            text.hasForbiddenChars() -> FieldError.INVALID_TEXT
            else -> null
        }

    private fun gtinError(gtin: String): FieldError? =
        when {
            gtin.isEmpty() -> null
            !Gtin.isDigits(gtin) || gtin.length !in GTIN_LENGTHS -> FieldError.GTIN_LENGTH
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

/** The kcal the "fix" button offers: what the macros add up to, never above the physical limit. */
internal fun suggestedKcal(expected: Double): Int =
    expected.roundToInt().coerceAtMost(NutrientPlausibility.MAX_KCAL_PER_100G.roundToInt())

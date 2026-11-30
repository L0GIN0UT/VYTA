package app.vyta.shared.scanner

import app.vyta.shared.barcode.BarcodeParser
import app.vyta.shared.barcode.BarcodeResult
import app.vyta.shared.barcode.InvalidReason

/** What a typed product code amounts to. */
sealed interface ManualCodeCheck {
    /** Nothing typed yet. */
    data object Empty : ManualCodeCheck

    /** A valid code: [outcome] is what the camera would have reported for it. */
    data class Valid(
        val outcome: ScanOutcome,
    ) : ManualCodeCheck

    /** Not 8, 12, 13 or 14 digits. */
    data object BadLength : ManualCodeCheck

    /** The right length but the check digit does not fit: a typo. */
    data object BadChecksum : ManualCodeCheck
}

/** Typing a code by hand: the rules are the camera's, through the same parser. */
object ManualCode {
    const val MAX_DIGITS = 14

    /** The code lengths a product code can have (EAN-8, UPC-A, EAN-13, GTIN-14). */
    val VALID_LENGTHS: Set<Int> = setOf(8, 12, 13, 14)

    /** Keeps digits only (pasted spaces and dashes are dropped) and at most [MAX_DIGITS] of them. */
    fun sanitize(text: String): String = text.filter { it in '0'..'9' }.take(MAX_DIGITS)

    fun check(code: String): ManualCodeCheck =
        when {
            code.isEmpty() -> ManualCodeCheck.Empty
            code.length !in VALID_LENGTHS -> ManualCodeCheck.BadLength
            else -> fromParser(BarcodeParser.parse(code))
        }

    private fun fromParser(result: BarcodeResult): ManualCodeCheck =
        when (result) {
            is BarcodeResult.Product -> {
                ManualCodeCheck.Valid(ScanOutcome.Product(result.gtin14, result.gtinDisplay))
            }

            is BarcodeResult.NotAProduct -> {
                ManualCodeCheck.Valid(ScanOutcome.NotAProduct(result.reason))
            }

            is BarcodeResult.Invalid -> {
                invalid(result)
            }
        }

    private fun invalid(result: BarcodeResult.Invalid): ManualCodeCheck =
        when (result.reason) {
            InvalidReason.BAD_LENGTH -> ManualCodeCheck.BadLength
            else -> ManualCodeCheck.BadChecksum
        }
}

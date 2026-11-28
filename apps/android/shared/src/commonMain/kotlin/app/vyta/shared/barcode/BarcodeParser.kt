@file:Suppress("ReturnCount", "MagicNumber") // guard clauses; AIM id / prefix tables

package app.vyta.shared.barcode

import app.vyta.shared.barcode.BarcodeResult.Invalid
import app.vyta.shared.barcode.BarcodeResult.NotAProduct
import app.vyta.shared.barcode.BarcodeResult.Product

/**
 * Pure offline barcode parser: retail symbologies (EAN-13/8, UPC-A/E, GTIN-14) and GS1 element strings
 * (DataMatrix incl. Chestny Znak, GS1-128, GS1 QR). Never throws and never logs; output of arbitrary input
 * is always a [BarcodeResult].
 */
object BarcodeParser {
    const val MAX_LENGTH = 512
    private const val FIRST_PRINTABLE = ' '
    private const val LAST_PRINTABLE = '~'
    private const val SYMBOLOGY_ID_LENGTH = 3

    fun parse(raw: String, format: Symbology? = null): BarcodeResult {
        if (raw.length > MAX_LENGTH) return Invalid(InvalidReason.TOO_LONG)
        val trimmed = raw.trim('\r', '\n')
        if (trimmed.isEmpty()) return Invalid(InvalidReason.EMPTY)
        if (trimmed.any { it != GS && (it < FIRST_PRINTABLE || it > LAST_PRINTABLE) }) {
            return Invalid(InvalidReason.ILLEGAL_CHARACTER)
        }
        val hasId = trimmed.length > SYMBOLOGY_ID_LENGTH && trimmed[0] == ']'
        val idFormat = if (hasId) symbologyFromId(trimmed.substring(1, SYMBOLOGY_ID_LENGTH)) else null
        val body = (if (hasId) trimmed.substring(SYMBOLOGY_ID_LENGTH) else trimmed).trimStart(GS)
        if (body.isEmpty()) return Invalid(InvalidReason.EMPTY)
        return route(body, format ?: idFormat)
    }

    private fun route(body: String, symbology: Symbology?): BarcodeResult =
        when (symbology) {
            Symbology.EAN_13, Symbology.EAN_8, Symbology.UPC_A, Symbology.UPC_E -> retail(body, symbology)
            Symbology.DATA_MATRIX -> gs1(body, BarcodeSource.GS1_DATAMATRIX)
            Symbology.CODE_128 -> gs1(body, BarcodeSource.GS1_128)
            Symbology.QR_CODE -> gs1(body, BarcodeSource.GS1_QR)
            Symbology.OTHER, null -> guess(body)
        }

    private fun guess(body: String): BarcodeResult {
        val byLength = if (Gtin.isDigits(body)) retailByLength(body) else null
        return byLength ?: gs1(body, BarcodeSource.GS1_DATAMATRIX)
    }

    private fun retailByLength(digits: String): BarcodeResult? =
        when (digits.length) {
            EAN8_LENGTH -> retail(digits, Symbology.EAN_8)
            UPCA_LENGTH -> retail(digits, Symbology.UPC_A)
            EAN13_LENGTH -> retail(digits, Symbology.EAN_13)
            GTIN14_LENGTH -> product(digits, BarcodeSource.GTIN14, Gtin.display(digits), false, false)
            else -> null
        }

    private fun retail(code: String, symbology: Symbology): BarcodeResult {
        if (!Gtin.isDigits(code)) return Invalid(InvalidReason.NOT_NUMERIC)
        val (expectedLength, source) =
            when (symbology) {
                Symbology.EAN_13 -> EAN13_LENGTH to BarcodeSource.EAN13
                Symbology.EAN_8 -> EAN8_LENGTH to BarcodeSource.EAN8
                Symbology.UPC_A -> UPCA_LENGTH to BarcodeSource.UPCA
                else -> EAN8_LENGTH to BarcodeSource.UPCE
            }
        if (code.length != expectedLength) return Invalid(InvalidReason.BAD_LENGTH)
        val full = if (source == BarcodeSource.UPCE) Gtin.upcEToUpcA(code) else code
        if (full == null) return Invalid(InvalidReason.BAD_LENGTH)
        // UPC-E check digit equals the check digit of its UPC-A expansion.
        return product(Gtin.toGtin14(full), source, full, false, false)
    }

    private fun gs1(body: String, source: BarcodeSource): BarcodeResult {
        val fields = Gs1ElementString.parse(body)
        if (fields == null) {
            val plain = if (Gtin.isDigits(body)) retailByLength(body) else null
            return plain ?: Invalid(InvalidReason.NO_GTIN)
        }
        if (fields.gtin.length != GTIN14_LENGTH) return Invalid(InvalidReason.MALFORMED_GS1)
        return product(fields.gtin, source, Gtin.display(fields.gtin), fields.serial != null, fields.hasCryptoKey)
    }

    private fun product(
        gtin14: String,
        source: BarcodeSource,
        display: String,
        hasSerial: Boolean,
        crypto: Boolean,
    ): BarcodeResult {
        if (!Gtin.hasValidCheckDigit(gtin14)) return Invalid(InvalidReason.BAD_CHECK_DIGIT)
        val reason = notAProductReason(gtin14)
        return if (reason != null) NotAProduct(reason, gtin14) else Product(gtin14, display, hasSerial, source, crypto)
    }

    /** Prefix is read from the EAN-13 part of the GTIN-14 (drop the indicator digit). */
    private fun notAProductReason(gtin14: String): NotAProductReason? {
        val ean = gtin14.substring(1)
        val p2 = ean.substring(0, 2).toInt()
        val p3 = ean.substring(0, 3).toInt()
        return when {
            p2 == 2 || p2 == 4 || p2 in 20..29 -> NotAProductReason.IN_STORE
            p2 == 5 || p2 == 98 || p2 == 99 -> NotAProductReason.COUPON
            p3 in 977..979 -> NotAProductReason.BOOK
            else -> null
        }
    }

    // AIM symbology identifiers (ISO/IEC 15424): ]E0 EAN/UPC, ]E4 EAN-8, ]C1 GS1-128, ]d2 GS1 DataMatrix,
    // ]Q3 GS1 QR Code.
    private fun symbologyFromId(id: String): Symbology? =
        when (id) {
            "E0", "E3" -> Symbology.EAN_13
            "E4" -> Symbology.EAN_8
            "C1" -> Symbology.CODE_128
            "d1", "d2" -> Symbology.DATA_MATRIX
            "Q3" -> Symbology.QR_CODE
            else -> null
        }
}

@file:Suppress("ReturnCount", "MagicNumber", "TooManyFunctions") // guard clauses; AIM id / prefix tables

package app.vyta.shared.barcode

import app.vyta.shared.barcode.BarcodeResult.Invalid
import app.vyta.shared.barcode.BarcodeResult.NotAProduct
import app.vyta.shared.barcode.BarcodeResult.Product

/**
 * Pure offline barcode parser: retail symbologies (EAN-13/8, UPC-A/E, GTIN-14) and GS1 codes (element
 * strings from DataMatrix incl. Chestny Znak and GS1-128, bracketed HRI, Digital Link URIs). Never throws
 * and never logs; output for arbitrary input is always a [BarcodeResult]. Marking-code contents (serial,
 * crypto) are discarded; only the GTIN and presence flags are returned.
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
        val rest = (if (hasId) trimmed.substring(SYMBOLOGY_ID_LENGTH) else trimmed).trimStart(GS)
        if (rest.isEmpty()) return Invalid(InvalidReason.EMPTY)
        val (idFormat, body) = if (hasId) applyId(trimmed.substring(1, SYMBOLOGY_ID_LENGTH), rest) else null to rest
        return route(body, format ?: idFormat)
    }

    private fun route(body: String, symbology: Symbology?): BarcodeResult =
        when (symbology) {
            Symbology.EAN_13, Symbology.EAN_8, Symbology.UPC_A, Symbology.UPC_E -> {
                retail(body, symbology)
            }

            Symbology.DATA_MATRIX -> {
                gs1(body, BarcodeSource.GS1_DATAMATRIX)
            }

            Symbology.CODE_128 -> {
                gs1(body, BarcodeSource.GS1_128)
            }

            Symbology.QR_CODE -> {
                gs1(body, BarcodeSource.GS1_QR)
            }

            Symbology.OTHER, null -> {
                if (Gtin.isDigits(body)) retailByLength(body) else gs1(body, BarcodeSource.GS1_UNKNOWN)
            }
        }

    private fun retailByLength(digits: String): BarcodeResult =
        when (digits.length) {
            EAN8_LENGTH -> eightDigits(digits)
            UPCA_LENGTH -> retail(digits, Symbology.UPC_A)
            EAN13_LENGTH -> retail(digits, Symbology.EAN_13)
            GTIN14_LENGTH -> product(digits, BarcodeSource.GTIN14, Gtin.display(digits), false, false)
            else -> gs1(digits, BarcodeSource.GS1_UNKNOWN)
        }

    /** 8 digits with no symbology hint: EAN-8, or UPC-E when EAN-8 fails and the number system is 0/1. */
    private fun eightDigits(digits: String): BarcodeResult {
        val ean8 = retail(digits, Symbology.EAN_8)
        if (ean8 is Invalid && ean8.reason == InvalidReason.BAD_CHECK_DIGIT && digits[0] in '0'..'1') {
            val upcE = retail(digits, Symbology.UPC_E)
            if (upcE !is Invalid) return upcE
        }
        return ean8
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
            return if (Gtin.isDigits(body)) {
                retailOnly(body)
            } else {
                Invalid(InvalidReason.NO_GTIN)
            }
        }
        if (fields.gtin.length != GTIN14_LENGTH) return Invalid(InvalidReason.MALFORMED_GS1)
        return product(fields.gtin, source, Gtin.display(fields.gtin), fields.hasSerial, fields.hasCryptoKey)
    }

    /** Plain digits reached through a GS1 route (e.g. non-GS1 Code 128): accept the retail lengths only. */
    private fun retailOnly(digits: String): BarcodeResult =
        when (digits.length) {
            EAN8_LENGTH, UPCA_LENGTH, EAN13_LENGTH, GTIN14_LENGTH -> retailByLength(digits)
            else -> Invalid(InvalidReason.NO_GTIN)
        }

    private fun product(
        gtin14: String,
        source: BarcodeSource,
        display: String,
        hasSerial: Boolean,
        hasCryptoKey: Boolean,
    ): BarcodeResult {
        if (!Gtin.hasValidCheckDigit(gtin14)) return Invalid(InvalidReason.BAD_CHECK_DIGIT)
        val reason = notAProductReason(gtin14, source)
        return if (reason != null) {
            NotAProduct(reason, gtin14)
        } else {
            Product(gtin14, display, hasSerial, source, hasCryptoKey)
        }
    }

    private fun notAProductReason(gtin14: String, source: BarcodeSource): NotAProductReason? {
        // Indicator digit 9: variable-measure trade item (GS1 General Specifications 2.1.3).
        if (gtin14[0] == '9') return NotAProductReason.VARIABLE_MEASURE
        // RCN-8: GTIN-8 beginning with 0 or 2 is restricted circulation.
        if (source == BarcodeSource.EAN8 && gtin14[GTIN14_LENGTH - EAN8_LENGTH] in "02") {
            return NotAProductReason.IN_STORE
        }
        // Prefix is read from the EAN-13 part of the GTIN-14 (drop the indicator digit).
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

    /**
     * AIM symbology identifiers (ISO/IEC 15424): ]E0 EAN/UPC (EAN-13, UPC-A and UPC-E all share it, so route by
     * body length), ]E3 EAN-13 with add-on (add-on dropped), ]E4 EAN-8, ]C1 GS1-128, ]d1/]d2 DataMatrix,
     * ]Q3 GS1 QR Code. Returns the symbology hint and the (possibly shortened) body.
     */
    private fun applyId(id: String, body: String): Pair<Symbology?, String> =
        when (id) {
            "E0" -> {
                (if (Gtin.isDigits(body)) lengthSymbology(body.length) else null) to body
            }

            "E3" -> {
                Symbology.EAN_13 to
                    if (Gtin.isDigits(body) && body.length > EAN13_LENGTH) body.take(EAN13_LENGTH) else body
            }

            "E4" -> {
                Symbology.EAN_8 to body
            }

            "C1" -> {
                Symbology.CODE_128 to body
            }

            "d1", "d2" -> {
                Symbology.DATA_MATRIX to body
            }

            "Q3" -> {
                Symbology.QR_CODE to body
            }

            else -> {
                null to body
            }
        }

    private fun lengthSymbology(length: Int): Symbology? =
        when (length) {
            EAN8_LENGTH -> Symbology.UPC_E
            UPCA_LENGTH -> Symbology.UPC_A
            EAN13_LENGTH -> Symbology.EAN_13
            else -> null
        }
}

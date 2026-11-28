package app.vyta.shared.barcode

/** Barcode symbology as reported by the scanner (platform layer maps its own constants to this). */
enum class Symbology { EAN_13, EAN_8, UPC_A, UPC_E, DATA_MATRIX, CODE_128, QR_CODE, OTHER }

/** Where the product code came from. */
enum class BarcodeSource { EAN13, EAN8, UPCA, UPCE, GS1_DATAMATRIX, GS1_128, GS1_QR, GS1_UNKNOWN, GTIN14 }

enum class NotAProductReason {
    /** In-store / restricted circulation: EAN prefixes 02, 04, 20-29 (UPC number systems 2 and 4). */
    IN_STORE,

    /** Coupons and refund receipts: EAN prefixes 05, 98, 99. */
    COUPON,

    /** GTIN-14 with indicator digit 9: variable-measure trade item. */
    VARIABLE_MEASURE,

    /** ISBN / ISMN / ISSN bookland: EAN prefixes 977, 978, 979. */
    BOOK,
}

enum class InvalidReason {
    EMPTY,
    TOO_LONG,
    ILLEGAL_CHARACTER,
    BAD_LENGTH,
    NOT_NUMERIC,
    BAD_CHECK_DIGIT,
    NO_GTIN,
    MALFORMED_GS1,
}

sealed interface BarcodeResult {
    /**
     * A product code.
     *
     * @property gtin14 canonical 14-digit GTIN with leading zeros.
     * @property gtinDisplay EAN-13 / EAN-8 / UPC-A form when applicable (what the user sees on the pack).
     * @property hasSerial true when a serial (AI 21) was present.
     * @property hasCryptoKey true when AI 91/92/93 (Chestny Znak crypto key / tail) was present.
     *
     * Marking-code contents (serial and crypto values) identify one physical pack and are discarded by the
     * parser: they are parsed only to delimit the GTIN and are never returned, stored or logged (spec 3.5).
     */
    data class Product(
        val gtin14: String,
        val gtinDisplay: String,
        val hasSerial: Boolean,
        val source: BarcodeSource,
        val hasCryptoKey: Boolean = false,
    ) : BarcodeResult

    /** A valid code that does not identify a catalog product. */
    data class NotAProduct(
        val reason: NotAProductReason,
        val gtin14: String,
    ) : BarcodeResult

    data class Invalid(
        val reason: InvalidReason,
    ) : BarcodeResult
}

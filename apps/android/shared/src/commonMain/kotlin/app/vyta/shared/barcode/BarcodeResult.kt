package app.vyta.shared.barcode

/** Barcode symbology as reported by the scanner (platform layer maps its own constants to this). */
enum class Symbology { EAN_13, EAN_8, UPC_A, UPC_E, DATA_MATRIX, CODE_128, QR_CODE, OTHER }

/** Where the product code came from. */
enum class BarcodeSource { EAN13, EAN8, UPCA, UPCE, GS1_DATAMATRIX, GS1_128, GS1_QR, GTIN14 }

enum class NotAProductReason {
    /** In-store / restricted circulation: EAN prefixes 02, 04, 20-29 (UPC number systems 2 and 4). */
    IN_STORE,

    /** Coupons and refund receipts: EAN prefixes 05, 98, 99. */
    COUPON,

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
     * @property serial AI 21 value when it could be determined unambiguously. Identifies one physical pack:
     * do not persist or log it (spec 3.5).
     * @property hasCryptoKey true when AI 91/92/93 (Chestny Znak crypto key / tail) was present. Values are
     * never kept.
     */
    data class Product(
        val gtin14: String,
        val gtinDisplay: String,
        val serial: String?,
        val source: BarcodeSource,
        val hasCryptoKey: Boolean = false,
    ) : BarcodeResult {
        // Serial is deliberately omitted so accidental logging cannot leak it.
        override fun toString(): String =
            "Product(gtin14=$gtin14, source=$source, hasSerial=${serial != null}, hasCryptoKey=$hasCryptoKey)"
    }

    /** A valid code that does not identify a catalog product. */
    data class NotAProduct(
        val reason: NotAProductReason,
        val gtin14: String,
    ) : BarcodeResult

    data class Invalid(
        val reason: InvalidReason,
    ) : BarcodeResult
}

@file:Suppress("MagicNumber", "ReturnCount") // GS1 spec tables and guard clauses read clearer inline

package app.vyta.shared.barcode

internal const val GTIN14_LENGTH = 14
internal const val EAN13_LENGTH = 13
internal const val EAN8_LENGTH = 8
internal const val UPCA_LENGTH = 12
private const val MOD = 10
private const val WEIGHT_ODD = 3
private const val UPCE_MIDDLE_END = 7

internal object Gtin {
    fun isDigits(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' }

    /** GS1 mod-10 over a full code (data digits + trailing check digit). Input must be all digits. */
    fun hasValidCheckDigit(code: String): Boolean {
        if (code.length < 2) return false
        var sum = 0
        for ((i, ch) in code.reversed().withIndex()) {
            val d = ch - '0'
            sum += if (i % 2 == 0) d else d * WEIGHT_ODD
        }
        return sum % MOD == 0
    }

    fun toGtin14(code: String): String = code.padStart(GTIN14_LENGTH, '0')

    /**
     * The zero-padded GTIN-14 of a stored code: 8..14 digits, otherwise null (same rule as the server's generated
     * `gtin14` column and the SQL backfill of migration 5).
     */
    fun gtin14OrNull(code: String?): String? =
        code?.takeIf { it.length in EAN8_LENGTH..GTIN14_LENGTH && isDigits(it) }?.let(::toGtin14)

    /** UPC-E (8 digits: number system, 6 digits, check) to UPC-A (12 digits), GS1 General Specifications 5.2.2. */
    fun upcEToUpcA(upcE: String): String? {
        if (upcE.length != EAN8_LENGTH || !isDigits(upcE)) return null
        val ns = upcE[0]
        if (ns != '0' && ns != '1') return null
        val m = upcE.substring(1, UPCE_MIDDLE_END)
        val check = upcE[UPCE_MIDDLE_END]
        val body =
            when (m[5]) {
                '0', '1', '2' -> "${m.substring(0, 2)}${m[5]}00" + "00${m.substring(2, 5)}"
                '3' -> "${m.substring(0, 3)}00" + "000${m.substring(3, 5)}"
                '4' -> "${m.substring(0, 4)}0" + "0000${m[4]}"
                else -> m.substring(0, 5) + "0000${m[5]}"
            }
        return "$ns$body$check"
    }

    /** Display form: the shortest conventional representation of a GTIN-14. */
    fun display(gtin14: String): String =
        when {
            gtin14.startsWith("000000") -> gtin14.substring(GTIN14_LENGTH - EAN8_LENGTH)
            gtin14.startsWith("00") -> gtin14.substring(GTIN14_LENGTH - UPCA_LENGTH)
            gtin14.startsWith("0") -> gtin14.substring(1)
            else -> gtin14
        }
}

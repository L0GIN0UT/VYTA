@file:Suppress(
    "ReturnCount",
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LoopWithTooManyJumpStatements",
)

package app.vyta.shared.barcode

internal const val GS = '\u001D'

/** Parsed subset of a GS1 element string. Values of AI 91/92/93 are never retained. */
internal data class Gs1Fields(
    val gtin: String,
    val serial: String?,
    val hasCryptoKey: Boolean,
)

/**
 * GS1 element string parser (GS1 General Specifications, sections 3 and 7.8).
 *
 * Fixed-length AIs are cut by length; variable-length AIs end at GS or at end of data. Many scanners drop
 * the GS, so for AI 21 without a separator the Chestny Znak (CRPT) tail layouts are recognised by length,
 * see [splitSerialAndTail]. When a layout is not recognised the serial is reported as is (or null if it
 * cannot be bounded); the GTIN is returned regardless.
 */
internal object Gs1ElementString {
    private const val AI_GTIN = "01"
    private const val AI_SERIAL = "21"
    private const val AI_KEY = "91"
    private const val AI_SIGNATURE = "92"
    private const val AI_TAIL = "93"
    private const val KEY_LEN = 4
    private const val SHORT_TAIL_DATA = 4
    private const val SIGNATURE_DATA = 44
    private const val AI_LEN = 2
    private const val DATE_LEN = 6
    private const val SSCC_LEN = 18
    private const val MEASURE_AI_LEN = 4
    private const val MAX_SHORT = 20
    private const val MAX_MEDIUM = 30
    private const val MAX_LONG = 90

    private val fixed =
        mapOf(
            "00" to SSCC_LEN,
            "01" to GTIN14_LENGTH,
            "02" to GTIN14_LENGTH,
            "20" to 2,
            "11" to DATE_LEN,
            "12" to DATE_LEN,
            "13" to DATE_LEN,
            "15" to DATE_LEN,
            "16" to DATE_LEN,
            "17" to DATE_LEN,
        )

    private val variable =
        mapOf(
            "10" to MAX_SHORT,
            "21" to MAX_SHORT,
            "22" to MAX_SHORT,
            "30" to 8,
            "37" to 8,
            "240" to MAX_MEDIUM,
            "241" to MAX_MEDIUM,
            "243" to MAX_SHORT,
            "250" to MAX_MEDIUM,
            "251" to MAX_MEDIUM,
            "253" to MAX_MEDIUM,
            "254" to MAX_SHORT,
            "400" to MAX_MEDIUM,
            "401" to MAX_MEDIUM,
            "403" to MAX_MEDIUM,
            "420" to MAX_SHORT,
            "421" to 12,
            "90" to MAX_MEDIUM,
            "91" to MAX_LONG,
            "92" to MAX_LONG,
            "93" to MAX_LONG,
            "94" to MAX_LONG,
            "95" to MAX_LONG,
            "96" to MAX_LONG,
            "97" to MAX_LONG,
            "98" to MAX_LONG,
            "99" to MAX_LONG,
        )

    private class VarRead(
        val value: String,
        val next: Int,
        val tail: Boolean,
    )

    /** Returns null when [s] holds no AI 01 (or is malformed before one is found). */
    fun parse(s: String): Gs1Fields? {
        var pos = 0
        var gtin: String? = null
        var serial: String? = null
        var key = false
        while (pos < s.length) {
            if (s[pos] == GS) {
                pos++
                continue
            }
            val ai = fixedAi(s, pos)
            if (ai != null) {
                val (aiLen, dataLen) = ai
                val value = s.substringOrNull(pos + aiLen, pos + aiLen + dataLen)
                if (value == null || !Gtin.isDigits(value)) break
                if (gtin == null && s.startsWith(AI_GTIN, pos)) gtin = value
                pos += aiLen + dataLen
                continue
            }
            val vr = variableAi(s, pos) ?: break
            val aiName = s.substring(pos, pos + vr.first)
            val read = readVariable(aiName, s, pos + vr.first, vr.second) ?: break
            if (aiName == AI_SERIAL && serial == null) serial = read.value
            if (read.tail || aiName == AI_KEY || aiName == AI_SIGNATURE || aiName == AI_TAIL) key = true
            pos = read.next
        }
        return gtin?.let { Gs1Fields(it, serial, key) }
    }

    private fun readVariable(
        ai: String,
        s: String,
        start: Int,
        max: Int,
    ): VarRead? {
        val gsAt = s.indexOf(GS, start).let { if (it < 0) s.length else it }
        val chunk = s.substring(start, gsAt)
        val after = if (gsAt < s.length) gsAt + 1 else gsAt
        if (ai == AI_SERIAL) {
            splitSerialAndTail(chunk)?.let { return VarRead(it, after, true) }
        }
        if (ai == AI_KEY && chunk.length == KEY_LEN + AI_LEN + SIGNATURE_DATA &&
            chunk.startsWith(AI_SIGNATURE, KEY_LEN)
        ) {
            return VarRead(chunk.take(KEY_LEN), start + KEY_LEN, false) // GS dropped before AI 92
        }
        return if (chunk.length in 1..max) VarRead(chunk, after, false) else null
    }

    /**
     * Chestny Znak unseparated tails after the serial (AI 21), per public CRPT marking-code descriptions:
     *  - short crypto tail `93` + 4 chars (food, dairy, packaged water, ...);
     *  - full `91` + 4 chars + `92` + 44 chars (e.g. tobacco, footwear).
     * Tails have fixed length so they are cut from the END of the chunk, which stays correct when the serial
     * itself contains "93"/"91". Returns the serial, or null if no known layout fits. A plain serial that
     * happens to have "93" exactly 6 characters from its end would be cut short (documented limitation).
     */
    internal fun splitSerialAndTail(chunk: String): String? {
        val full = AI_LEN + KEY_LEN + AI_LEN + SIGNATURE_DATA
        val short = AI_LEN + SHORT_TAIL_DATA
        return when {
            chunk.length > full && chunk.startsWith(AI_KEY, chunk.length - full) &&
                chunk.startsWith(AI_SIGNATURE, chunk.length - full + AI_LEN + KEY_LEN) -> {
                chunk.substring(0, chunk.length - full)
            }

            chunk.length > short && chunk.startsWith(AI_TAIL, chunk.length - short) -> {
                chunk.substring(0, chunk.length - short)
            }

            else -> {
                null
            }
        }
    }

    private fun fixedAi(s: String, pos: Int): Pair<Int, Int>? {
        s.substringOrNull(pos, pos + AI_LEN)?.let { fixed[it] }?.let { return AI_LEN to it }
        val ai4 = s.substringOrNull(pos, pos + MEASURE_AI_LEN)
        // 31xx-36xx: measures, 6 digits of data.
        if (ai4 != null && ai4[0] == '3' && ai4[1] in '1'..'6' && Gtin.isDigits(ai4)) {
            return MEASURE_AI_LEN to DATE_LEN
        }
        return null
    }

    private fun variableAi(s: String, pos: Int): Pair<Int, Int>? {
        for (len in AI_LEN..AI_LEN + 1) {
            val ai = s.substringOrNull(pos, pos + len) ?: return null
            variable[ai]?.let { return len to it }
        }
        return null
    }

    private fun String.substringOrNull(from: Int, to: Int): String? =
        if (to <= length && from <= to) substring(from, to) else null
}

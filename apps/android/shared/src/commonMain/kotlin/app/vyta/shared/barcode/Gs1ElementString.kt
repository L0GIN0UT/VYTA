@file:Suppress(
    "ReturnCount",
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LoopWithTooManyJumpStatements",
    "MagicNumber",
)

package app.vyta.shared.barcode

internal const val GS = '\u001D'

/**
 * What the parser keeps from a GS1 code: the GTIN and presence flags only. Serial (AI 21) and crypto
 * (AI 91/92/93) contents are discarded.
 */
internal data class Gs1Fields(
    val gtin: String,
    val hasSerial: Boolean,
    val hasCryptoKey: Boolean,
)

/**
 * GS1 parser for element strings, bracketed HRI `(01)...(21)...` and GS1 Digital Link URIs
 * (GS1 General Specifications sections 3, 7.8; GS1 Digital Link standard).
 *
 * Fixed-length AIs are cut by length; variable-length AIs end at GS or at end of data. Many scanners drop
 * the GS, so for AI 21 / 91 at end of data the Chestny Znak (CRPT) tail layouts are recognised by length,
 * see [splitSerialAndTail]. When a layout is not recognised the remaining data is dropped; the GTIN is
 * returned regardless. Serial and crypto values are discarded, only presence flags survive.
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
    private const val MAX_AI_LEN = 4
    private const val MAX_SHORT = 20
    private const val MAX_MEDIUM = 30
    private const val MAX_LONG = 90
    private const val GLN_LEN = 13
    private const val MIN_GTIN_LEN = 8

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
            "402" to 17,
            "410" to GLN_LEN,
            "411" to GLN_LEN,
            "412" to GLN_LEN,
            "413" to GLN_LEN,
            "414" to GLN_LEN,
            "415" to GLN_LEN,
            "416" to GLN_LEN,
            "417" to GLN_LEN,
            "422" to 3,
            "424" to 3,
            "426" to 3,
            "7003" to 10,
            "8005" to DATE_LEN,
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

    private class Acc {
        var gtin: String? = null
        var serial = false
        var key = false

        fun add(ai: String, value: String) {
            when (ai) {
                AI_GTIN -> {
                    if (gtin == null && Gtin.isDigits(value) && value.length in MIN_GTIN_LEN..GTIN14_LENGTH) {
                        gtin = Gtin.toGtin14(value)
                    }
                }

                AI_SERIAL -> {
                    serial = true
                }

                AI_KEY, AI_SIGNATURE, AI_TAIL -> {
                    key = true
                }
            }
        }

        fun toFields(): Gs1Fields? = gtin?.let { Gs1Fields(it, serial, key) }
    }

    private class VarRead(
        val next: Int,
        val tail: Boolean,
    )

    /** Returns null when [s] holds no usable AI 01. */
    fun parse(s: String): Gs1Fields? =
        when {
            s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true) -> {
                parseDigitalLink(s)
            }

            s.startsWith("(") -> {
                parseBracketed(s)
            }

            else -> {
                parseElementString(s)
            }
        }

    private fun parseBracketed(s: String): Gs1Fields? {
        val acc = Acc()
        for (part in s.drop(1).split('(')) {
            if (')' !in part) break
            acc.add(part.substringBefore(')'), part.substringAfter(')'))
        }
        return acc.toFields()
    }

    private fun parseDigitalLink(s: String): Gs1Fields? {
        val noFragment = s.substringBefore('#')
        val path = noFragment.substringBefore('?')
        val query = noFragment.substringAfter('?', "")
        val segments = path.substringAfter("://").split('/')
        val acc = Acc()
        var i = 1 // segment 0 is the host
        while (i < segments.size) {
            if (i + 1 < segments.size && isAiLike(segments[i])) {
                acc.add(segments[i], segments[i + 1])
                i += 2
            } else {
                i++
            }
        }
        for (pair in query.split('&')) {
            val key = pair.substringBefore('=')
            if (isAiLike(key)) acc.add(key, pair.substringAfter('=', ""))
        }
        return acc.toFields()
    }

    private fun isAiLike(s: String) = s.length in AI_LEN..MAX_AI_LEN && Gtin.isDigits(s)

    private fun parseElementString(s: String): Gs1Fields? {
        var pos = 0
        val acc = Acc()
        while (pos < s.length) {
            if (s[pos] == GS) {
                pos++
                continue
            }
            val fx = fixedAi(s, pos)
            if (fx != null) {
                val (aiLen, dataLen) = fx
                val value = s.substringOrNull(pos + aiLen, pos + aiLen + dataLen)
                if (value == null || !Gtin.isDigits(value)) break
                acc.add(s.substring(pos, pos + aiLen), value)
                pos += aiLen + dataLen
                continue
            }
            val vr = variableAi(s, pos) ?: break
            val ai = s.substring(pos, pos + vr.first)
            acc.add(ai, "") // presence is recorded even when the value cannot be bounded
            val read = readVariable(ai, s, pos + vr.first, vr.second) ?: break
            if (read.tail) acc.key = true
            pos = read.next
        }
        return acc.toFields()
    }

    private fun readVariable(
        ai: String,
        s: String,
        start: Int,
        max: Int,
    ): VarRead? {
        val gsIndex = s.indexOf(GS, start)
        val atEnd = gsIndex < 0
        val end = if (atEnd) s.length else gsIndex
        val chunk = s.substring(start, end)
        val after = if (atEnd) end else end + 1
        // The GS-less heuristics only make sense when the chunk ran to end of data, not to a real GS.
        if (atEnd && ai == AI_SERIAL && splitSerialAndTail(chunk) != null) return VarRead(after, true)
        if (atEnd && ai == AI_KEY && chunk.length == KEY_LEN + AI_LEN + SIGNATURE_DATA &&
            chunk.startsWith(AI_SIGNATURE, KEY_LEN)
        ) {
            return VarRead(start + KEY_LEN, false) // GS dropped before AI 92
        }
        return if (chunk.length in 1..max) VarRead(after, false) else null
    }

    /**
     * Chestny Znak unseparated tails after the serial (AI 21), per public CRPT marking-code descriptions:
     *  - short crypto tail `93` + 4 chars (food, dairy, packaged water, ...);
     *  - full `91` + 4 chars + `92` + 44 chars (e.g. tobacco, footwear).
     * Tails have fixed length so they are cut from the END of the chunk, which stays correct when the serial
     * itself contains "93"/"91". Returns the serial part, or null if no known layout fits. Used only to find
     * the tail; callers discard the value. A plain serial with "93" exactly 6 characters from its end that
     * ran to end of data would be misread as having a tail (documented limitation).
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
        for (len in AI_LEN..MAX_AI_LEN) {
            val ai = s.substringOrNull(pos, pos + len) ?: break
            fixed[ai]?.let { return len to it }
        }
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

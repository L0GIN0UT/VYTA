package app.vyta.shared.common

private const val FIRST_PRINTABLE = 0x20
private const val DELETE = 0x7F
private const val LAST_C1_CONTROL = 0x9F
private val BIDI_EMBEDDING = 0x202A..0x202E
private val BIDI_ISOLATE = 0x2066..0x2069

/**
 * Characters the server rejects in every text field: C0 controls (U+0000..U+001F), DEL and C1 controls
 * (U+007F..U+009F), bidi overrides (U+202A..U+202E, U+2066..U+2069) and lone UTF-16 surrogates. Keep in sync
 * with the backend validator.
 */
fun String.hasForbiddenChars(): Boolean =
    withIndex().any { (index, char) ->
        val code = char.code
        code < FIRST_PRINTABLE || code in DELETE..LAST_C1_CONTROL || code in BIDI_EMBEDDING || code in BIDI_ISOLATE ||
            isLoneSurrogate(index)
    }

private fun String.isLoneSurrogate(index: Int): Boolean =
    when {
        this[index].isHighSurrogate() -> getOrNull(index + 1)?.isLowSurrogate() != true
        this[index].isLowSurrogate() -> getOrNull(index - 1)?.isHighSurrogate() != true
        else -> false
    }

/**
 * Length in Unicode code points (what the Pydantic validators of the server count), not UTF-16 units: an emoji
 * is one character. Well-formed text only; lone surrogates are rejected by [hasForbiddenChars].
 */
fun String.codePointLength(): Int = count { !it.isLowSurrogate() }

/** True if the text is a usable name: non-blank, at most [max] code points once trimmed, no forbidden characters. */
fun isValidName(text: String, max: Int): Boolean =
    text.isNotBlank() && text.trim().codePointLength() <= max && !text.hasForbiddenChars()

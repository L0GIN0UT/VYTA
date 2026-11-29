package app.vyta.shared.presentation.food

/**
 * The first [max] code points of the text: an emoji (a surrogate pair) is never cut in half, and the limit counts
 * what the server counts (see `codePointLength`).
 */
internal fun String.takeCodePoints(max: Int): String {
    var count = 0
    for ((index, char) in withIndex()) {
        if (!char.isLowSurrogate()) count++
        if (count > max) return substring(0, index)
    }
    return this
}

/** Line breaks cannot be typed into single-line fields but can be pasted; each run becomes one space. */
internal fun String.withoutLineBreaks(): String = replace(Regex("""\s*[\r\n]+\s*"""), " ")

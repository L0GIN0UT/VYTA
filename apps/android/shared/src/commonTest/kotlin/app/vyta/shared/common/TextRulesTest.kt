package app.vyta.shared.common

import kotlin.test.Test
import kotlin.test.assertEquals

class TextRulesTest {
    @Test
    fun rejectsTheSameCharactersAsTheServer() {
        listOf(
            "\u0000",
            "\u001F",
            "\u007F",
            "\u0085",
            "\u009F",
            "\u202A",
            "\u202E",
            "\u2066",
            "\u2069",
            "\uD800",
            "\uDC00",
        ).forEach { assertEquals(true, "a${it}b".hasForbiddenChars(), "U+${it.first().code.toString(16)}") }
    }

    @Test
    fun acceptsOrdinaryTextIncludingEmojiAndNeighbours() {
        listOf("Овсянка", "Борщ 2.0", "a b", "\u00A0x", "\u2065", "\u202F", "\u206A", "🍎", "ё")
            .forEach { assertEquals(false, it.hasForbiddenChars(), it) }
    }

    @Test
    fun lengthCountsCodePointsLikeTheServer() {
        val apple = "\uD83C\uDF4E"
        assertEquals(1, apple.codePointLength())
        assertEquals(200, apple.repeat(200).codePointLength())
        assertEquals(true, isValidName(apple.repeat(200), 200), "400 UTF-16 units but 200 characters")
        assertEquals(false, isValidName(apple.repeat(201), 200))
    }
}

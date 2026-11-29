package app.vyta.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class HintSummaryTest {
    private val items = listOf("Овсянка 250 г", "Банан 1 шт", "Кофе 200 мл", "Мёд 10 г")

    private fun summary(max: Int, list: List<String> = items) = summarizeItems(list, max) { "ещё $it" }

    @Test
    fun everythingThatFitsIsKept() {
        assertEquals("Овсянка 250 г, Банан 1 шт, Кофе 200 мл, Мёд 10 г", summary(100))
    }

    @Test
    fun wholeTrailingItemsAreDroppedAndCounted() {
        assertEquals("Овсянка 250 г, Банан 1 шт, ещё 2", summary(32))
    }

    @Test
    fun noItemIsEverCutThroughItsNumber() {
        val result = summary(20)

        assertEquals("Овсянка 250 г, ещё 3", result)
        // The first item is kept whole even if it alone does not fit.
        assertEquals("Овсянка 250 г, ещё 3", summary(5))
    }

    @Test
    fun aSingleItemIsReturnedAsIs() {
        assertEquals("Овсянка 250 г", summary(3, listOf("Овсянка 250 г")))
        assertEquals("", summary(3, emptyList()))
    }
}

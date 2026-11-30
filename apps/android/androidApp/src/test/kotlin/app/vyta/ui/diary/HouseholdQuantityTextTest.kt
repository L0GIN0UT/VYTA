package app.vyta.ui.diary

import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val NBSP = ' '

/** The unit name is the user's own word and is never declined, so no count may produce "2 стаканчик". */
@RunWith(RobolectricTestRunner::class)
class HouseholdQuantityTextTest {
    @get:Rule
    val compose = createComposeRule()

    /** All counts in one composition: a compose rule can set its content only once per test. */
    private fun textsOf(vararg cases: Pair<Double, String>): List<String> {
        var texts = emptyList<String>()
        compose.setContent {
            texts = cases.map { (quantity, unit) -> householdQuantityText(quantity, unit) }
        }
        compose.waitForIdle()
        return texts
    }

    @Test
    fun exactlyOneReadsAsASingleUnit() {
        assertEquals(listOf("1${NBSP}стаканчик"), textsOf(1.0 to "стаканчик"))
    }

    @Test
    fun anyOtherCountPutsTheNumberAfterAMultiplicationSign() {
        val texts = textsOf(2.0 to "стаканчик", 5.5 to "упаковка", 0.5 to "стаканчик")

        assertEquals(
            listOf("стаканчик${NBSP}×${NBSP}2", "упаковка${NBSP}×${NBSP}5,5", "стаканчик${NBSP}×${NBSP}0,5"),
            texts,
        )
        assertFalse(texts.any { it.first().isDigit() }, "the number is never glued to a declined word")
    }
}

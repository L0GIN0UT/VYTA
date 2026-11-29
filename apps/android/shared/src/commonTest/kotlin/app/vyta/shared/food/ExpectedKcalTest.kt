@file:Suppress("MagicNumber")

package app.vyta.shared.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExpectedKcalTest {
    @Test
    fun usesAtwaterFactorsAndTwoPerGramOfFiber() {
        val n = Nutrients(kcal = 0.0, protein = 10.0, fat = 5.0, carbs = 50.0, fiber = 4.0)

        // 4 * (10 + 50) + 9 * 5 + 2 * 4
        assertEquals(293.0, NutrientPlausibility.expectedKcal(n), 1e-9)
    }

    @Test
    fun unknownFiberCountsAsZero() {
        assertEquals(
            4.0 * (11.5 + 66.0) + 9.0 * 2.8,
            NutrientPlausibility.expectedKcal(Nutrients(280.0, 11.5, 2.8, 66.0)),
            1e-9,
        )
    }

    @Test
    fun theMismatchCheckAgreesWithTheExpectedValue() {
        val consistent = Nutrients(335.0, 11.5, 2.8, 66.0)
        val off = consistent.copy(kcal = 200.0)

        assertFalse(NutrientPlausibility.kcalMismatch(consistent))
        assertTrue(NutrientPlausibility.kcalMismatch(off))
    }
}

@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.diary.Portion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PortionPreviewTest {
    private val buckwheat = Nutrients(343.0, 12.6, 3.3, 62.1, fiber = 10.3, sugar = 1.3, salt = 0.05)
    private val pack = FoodUnit("u-pack", "f", "упаковка", 800.0)

    @Test
    fun gramsScaleThePer100Values() {
        val preview = assertNotNull(PortionPreview.of(buckwheat, Portion.Grams(91.0), unit = null))

        assertEquals(91.0, preview.grams)
        assertEquals(343.0 * 0.91, preview.nutrients.kcal, 1e-9)
        assertEquals(10.3 * 0.91, assertNotNull(preview.nutrients.fiber), 1e-9)
    }

    @Test
    fun aUnitQuantityIsConvertedToGramsFirst() {
        val preview = assertNotNull(PortionPreview.of(buckwheat, Portion.OfUnit("u-pack", 0.5), pack))

        assertEquals(400.0, preview.grams)
        assertEquals(343.0 * 4, preview.nutrients.kcal, 1e-9)
    }

    @Test
    fun unknownOptionalValuesStayUnknown() {
        val bread = Nutrients(250.0, 8.0, 3.0, 49.0)

        val preview = assertNotNull(PortionPreview.of(bread, Portion.Grams(50.0), unit = null))

        assertNull(preview.nutrients.fiber)
    }

    @Test
    fun theUpperLimitIsInclusiveAndAnythingAboveIsRejected() {
        assertNotNull(PortionPreview.of(buckwheat, Portion.Grams(Limits.MAX_ENTRY_GRAMS), unit = null))
        assertNull(PortionPreview.of(buckwheat, Portion.Grams(Limits.MAX_ENTRY_GRAMS + 0.1), unit = null))
        assertNull(PortionPreview.of(buckwheat, Portion.OfUnit("u-pack", 6.5), pack))
    }

    @Test
    fun nonPositiveOrNonFiniteAmountsAreRejected() {
        listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY).forEach {
            assertNull(PortionPreview.of(buckwheat, Portion.Grams(it), unit = null), "grams $it")
            assertNull(PortionPreview.of(buckwheat, Portion.OfUnit("u-pack", it), pack), "quantity $it")
        }
    }

    @Test
    fun aUnitThatIsNotTheChosenOneIsRejected() {
        assertNull(PortionPreview.of(buckwheat, Portion.OfUnit("other", 1.0), pack))
        assertNull(PortionPreview.of(buckwheat, Portion.OfUnit("u-pack", 1.0), unit = null))
    }

    @Test
    fun remainingAfterSubtractsEatenAndThePortionAndRoundsOnce() {
        val preview = assertNotNull(PortionPreview.of(Nutrients(100.5, 0.0, 0.0, 0.0), Portion.Grams(100.0), null))

        // 2150 - round(1000.4 + 100.5) = 2150 - 1101
        assertEquals(1049, preview.remainingKcalAfter(planKcal = 2150, eatenKcal = 1000.4))
    }

    @Test
    fun remainingAfterIsNegativeWhenThePortionExceedsThePlan() {
        val preview = assertNotNull(PortionPreview.of(Nutrients(500.0, 0.0, 0.0, 0.0), Portion.Grams(100.0), null))

        assertEquals(-100, preview.remainingKcalAfter(planKcal = 2000, eatenKcal = 1600.0))
    }

    @Test
    fun kcalIsRoundedHalfUpForDisplay() {
        val preview = assertNotNull(PortionPreview.of(Nutrients(311.5, 0.0, 0.0, 0.0), Portion.Grams(100.0), null))

        assertEquals(312, preview.kcalRounded)
    }
}

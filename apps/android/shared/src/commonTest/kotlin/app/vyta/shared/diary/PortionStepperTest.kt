package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortionStepperTest {
    private val unit = ItemQuantity.Household("u1", "шт", quantity = 1.0, unitGrams = 120.0)

    @Test
    fun aMassStepsByTenGrams() {
        assertEquals(ItemQuantity.Mass(260.0), PortionStepper.step(ItemQuantity.Mass(250.0), up = true))
        assertEquals(ItemQuantity.Mass(240.0), PortionStepper.step(ItemQuantity.Mass(250.0), up = false))
    }

    @Test
    fun aStepThatWouldLeaveTheRangeStopsAtTheLimitAndOnlyThenIsRefused() {
        assertEquals(1.0, PortionStepper.step(ItemQuantity.Mass(10.0), up = false)?.grams)
        assertEquals(1.0, PortionStepper.step(ItemQuantity.Mass(5.0), up = false)?.grams)
        assertNull(PortionStepper.step(ItemQuantity.Mass(1.0), up = false))
        assertEquals(5000.0, PortionStepper.step(ItemQuantity.Mass(4995.0), up = true)?.grams)
        assertNull(PortionStepper.step(ItemQuantity.Mass(5000.0), up = true))
    }

    @Test
    fun aHouseholdUnitStepsByAHalfAndStopsAtAHalf() {
        assertEquals(1.5, (PortionStepper.step(unit, up = true) as ItemQuantity.Household).quantity)
        assertEquals(0.5, (PortionStepper.step(unit, up = false) as ItemQuantity.Household).quantity)
        assertNull(PortionStepper.step(unit.copy(quantity = 0.5), up = false))
    }

    @Test
    fun aHouseholdUnitStopsAtTheEntryLimitInGrams() {
        val big = unit.copy(quantity = 41.5) // 4980 g of 5000: the next half unit (60 g) would pass it
        val stepped = PortionStepper.step(big, up = true)

        assertEquals(5000.0, stepped?.grams ?: 0.0, 1e-6)
        assertNull(stepped?.let { PortionStepper.step(it, up = true) })
    }

    @Test
    fun aTypedValueIsClampedAndNonNumbersAreRefused() {
        assertEquals(5000.0, PortionStepper.typed(ItemQuantity.Mass(100.0), 1e9)?.grams)
        assertEquals(1.0, PortionStepper.typed(ItemQuantity.Mass(100.0), -5.0)?.grams)
        assertNull(PortionStepper.typed(ItemQuantity.Mass(100.0), Double.NaN))
        assertEquals(0.5, (PortionStepper.typed(unit, 0.0) as ItemQuantity.Household).quantity)
    }

    @Test
    fun outOfRangeTypingIsDetectedSoTheScreenCanSayWhy() {
        assertTrue(PortionStepper.isOutOfRange(ItemQuantity.Mass(100.0), 9000.0))
        assertTrue(PortionStepper.isOutOfRange(ItemQuantity.Mass(100.0), 0.0))
        assertFalse(PortionStepper.isOutOfRange(ItemQuantity.Mass(100.0), 250.0))
    }

    @Test
    fun scalingAnItemScalesItsNutrients() {
        val item = DiaryItem("e", "Овсянка", ItemQuantity.Mass(100.0), Nutrients(100.0, 10.0, 2.0, 12.0))

        val doubled = item.withQuantity(ItemQuantity.Mass(200.0))

        assertEquals(200, doubled.kcal)
        assertEquals(20.0, doubled.nutrients?.protein)
    }
}

package app.vyta.shared.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EPS = 1e-9

class NutrientsTest {
    private val oats = Nutrients(kcal = 370.0, protein = 13.0, fat = 7.0, carbs = 60.0, fiber = 10.0)

    @Test
    fun scalesPer100ToPortion() {
        val portion = oats.forGrams(50.0)
        assertEquals(185.0, portion.kcal, EPS)
        assertEquals(6.5, portion.protein, EPS)
        assertEquals(5.0, portion.fiber ?: -1.0, EPS)
    }

    @Test
    fun nullStaysNullNotZero() {
        val portion = oats.forGrams(200.0)
        assertNull(portion.sugar)
        assertNull(portion.salt)
        assertEquals(20.0, portion.fiber ?: -1.0, EPS)
    }

    @Test
    fun kcalIsTakenFromLabelNotRecomputedFromMacros() {
        val food = Nutrients(kcal = 100.0, protein = 50.0, fat = 50.0, carbs = 50.0)
        assertEquals(100.0, food.forGrams(100.0).kcal, EPS)
    }

    @Test
    fun strictSumIsNullWhenAnyItemIsUnknown() {
        val a = Nutrients(10.0, 1.0, 1.0, 1.0, fiber = 1.0, sugar = 2.0)
        val b = Nutrients(20.0, 2.0, 2.0, 2.0, fiber = null, sugar = 3.0)
        val sum = Nutrients.sum(listOf(a, b))
        assertEquals(30.0, sum.kcal, EPS)
        assertNull(sum.fiber)
        assertEquals(5.0, sum.sugar ?: -1.0, EPS)
        assertNull(sum.salt)
    }

    @Test
    fun sumOfEmptyIsZeroWithUnknownOptionals() {
        val sum = Nutrients.sum(emptyList())
        assertEquals(0.0, sum.kcal, EPS)
        assertNull(sum.fiber)
    }

    @Test
    fun unitConvertsQuantityToGrams() {
        val piece = FoodUnit(id = "u", foodId = "f", name = "шт", grams = 55.0)
        assertEquals(137.5, piece.toGrams(2.5), EPS)
    }
}

class PartialSumTest {
    @Test
    fun countsKnownAndUnknown() {
        val sum = PartialSum.of(listOf(1.0, null, 2.0, null, null))
        assertEquals(3.0, sum.sum, EPS)
        assertEquals(2, sum.known)
        assertEquals(3, sum.unknown)
        assertFalse(sum.isComplete)
        assertNull(sum.exactOrNull)
    }

    @Test
    fun completeSumIsExact() {
        val sum = PartialSum.of(listOf(1.5, 2.0))
        assertTrue(sum.isComplete)
        assertEquals(3.5, sum.exactOrNull ?: -1.0, EPS)
    }

    @Test
    fun emptyIsCompleteZero() {
        assertEquals(0.0, PartialSum.of(emptyList()).exactOrNull ?: -1.0, EPS)
    }
}

class RecipeMathTest {
    private val rice = Nutrients(350.0, 7.0, 1.0, 78.0, fiber = 1.0)
    private val chicken = Nutrients(120.0, 22.0, 3.0, 0.0, fiber = 0.0)

    @Test
    fun per100AccountsForCookedWeight() {
        // 200 g rice + 100 g chicken = 820 kcal, cooked down to 500 g.
        val per100 = RecipeMath.per100(listOf(Ingredient(rice, 200.0), Ingredient(chicken, 100.0)), 500.0)
        assertEquals(164.0, per100.kcal, EPS)
        assertEquals(7.2, per100.protein, EPS) // (14 + 22) / 5
        assertEquals(0.4, per100.fiber ?: -1.0, EPS) // (2 + 0) / 5
        assertNull(per100.salt)
    }

    @Test
    fun optionalValueIsKnownOnlyIfAllIngredientsKnowIt() {
        val noFiber = chicken.copy(fiber = null)
        val per100 = RecipeMath.per100(listOf(Ingredient(rice, 200.0), Ingredient(noFiber, 100.0)), 500.0)
        assertNull(per100.fiber)
    }

    @Test
    fun cookedWeightMustBePositive() {
        assertFailsWith<IllegalArgumentException> { RecipeMath.per100(emptyList(), 0.0) }
    }
}

class NutrientPlausibilityTest {
    private val ok =
        Nutrients(kcal = 370.0, protein = 13.0, fat = 7.0, carbs = 60.0, fiber = 10.0, sugar = 1.0, salt = 0.1)

    @Test
    fun plausibleFoodHasNoViolation() {
        assertNull(NutrientPlausibility.violation(ok))
    }

    @Test
    fun pureFatIsAllowedButNotMore() {
        assertNull(NutrientPlausibility.violation(Nutrients(900.0, 0.0, 100.0, 0.0)))
        assertEquals("kcal", NutrientPlausibility.violation(Nutrients(903.0, 0.0, 100.0, 0.0)))
    }

    @Test
    fun rejectsNegativeNonFiniteAndOver100g() {
        assertEquals("protein", NutrientPlausibility.violation(ok.copy(protein = -1.0)))
        assertEquals("fat", NutrientPlausibility.violation(ok.copy(fat = Double.NaN)))
        assertEquals("carbs", NutrientPlausibility.violation(ok.copy(carbs = 100.1)))
        assertEquals("salt", NutrientPlausibility.violation(ok.copy(salt = 101.0)))
    }

    @Test
    fun macroSumIncludingFiberMustFitIn100gWithEpsilon() {
        assertNull(NutrientPlausibility.violation(Nutrients(400.0, 30.0, 30.0, 40.5)))
        assertEquals("macros", NutrientPlausibility.violation(Nutrients(400.0, 30.0, 30.0, 40.6)))
        assertEquals("macros", NutrientPlausibility.violation(Nutrients(400.0, 30.0, 30.0, 35.0, fiber = 6.0)))
    }

    @Test
    fun sugarCannotExceedCarbsBeyondHalfGramTolerance() {
        assertNull(NutrientPlausibility.violation(ok.copy(sugar = 60.5)))
        assertEquals("sugar", NutrientPlausibility.violation(ok.copy(sugar = 60.6)))
    }

    @Test
    fun kcalMismatchCountsTwoKcalPerGramOfFiber() {
        // 4*10 + 4*50 + 9*5 = 285; fiber 40 g adds 80 kcal -> 365
        val withFiber = Nutrients(kcal = 365.0, protein = 10.0, fat = 5.0, carbs = 50.0, fiber = 0.0)
        assertTrue(NutrientPlausibility.kcalMismatch(withFiber.copy(kcal = 365.0)))
        assertFalse(NutrientPlausibility.kcalMismatch(withFiber.copy(fiber = 30.0, kcal = 345.0)))
        assertTrue(NutrientPlausibility.kcalMismatch(withFiber.copy(fiber = null, kcal = 365.0)))
    }

    @Test
    fun kcalMismatchToleranceIsTheSameWhicheverSideIsLarger() {
        // 100 kcal entered for macros worth 125: 25 off, 20% of the larger value is 25, so no mismatch.
        val entered100 = Nutrients(100.0, 0.0, 0.0, 31.25)
        // The reverse: 125 entered for macros worth 100.
        val entered125 = Nutrients(125.0, 25.0, 0.0, 0.0)
        assertFalse(NutrientPlausibility.kcalMismatch(entered100))
        assertFalse(NutrientPlausibility.kcalMismatch(entered125))
        assertTrue(NutrientPlausibility.kcalMismatch(entered100.copy(kcal = 99.0)))
    }

    @Test
    fun kcalMismatchUsesMaxOf20kcalAnd20Percent() {
        val computed = Nutrients(kcal = 4 * 10.0 + 4 * 50.0 + 9 * 5.0, protein = 10.0, fat = 5.0, carbs = 50.0) // 285
        assertFalse(NutrientPlausibility.kcalMismatch(computed))
        assertFalse(NutrientPlausibility.kcalMismatch(computed.copy(kcal = 285.0 + 50.0))) // within 20% of 335
        assertTrue(NutrientPlausibility.kcalMismatch(computed.copy(kcal = 285.0 + 80.0)))
        assertTrue(NutrientPlausibility.kcalMismatch(Nutrients(kcal = 100.0, protein = 0.0, fat = 0.0, carbs = 0.0)))
        assertFalse(NutrientPlausibility.kcalMismatch(Nutrients(kcal = 10.0, protein = 0.0, fat = 0.0, carbs = 0.0)))
    }
}

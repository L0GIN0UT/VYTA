package app.vyta.shared.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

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
    fun sumKeepsNullOnlyWhenAllNull() {
        val a = Nutrients(10.0, 1.0, 1.0, 1.0, fiber = null, sugar = 2.0)
        val b = Nutrients(20.0, 2.0, 2.0, 2.0, fiber = null, sugar = null)
        val sum = Nutrients.sum(listOf(a, b))
        assertEquals(30.0, sum.kcal, EPS)
        assertNull(sum.fiber)
        assertEquals(2.0, sum.sugar ?: -1.0, EPS)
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

class RecipeMathTest {
    @Test
    fun per100AccountsForCookedWeight() {
        // 200 g of rice (350 kcal/100 g) + 100 g chicken (120 kcal/100 g) = 820 kcal, cooked down to 500 g.
        val rice = Nutrients(350.0, 7.0, 1.0, 78.0)
        val chicken = Nutrients(120.0, 22.0, 3.0, 0.0, fiber = 0.0)
        val per100 = RecipeMath.per100(listOf(Ingredient(rice, 200.0), Ingredient(chicken, 100.0)), 500.0)
        assertEquals(164.0, per100.kcal, EPS)
        assertEquals(7.2, per100.protein, EPS) // (14 + 22) / 5
        assertEquals(0.0, per100.fiber ?: -1.0, EPS)
        assertNull(per100.salt)
    }

    @Test
    fun cookedWeightMustBePositive() {
        assertFailsWith<IllegalArgumentException> { RecipeMath.per100(emptyList(), 0.0) }
    }
}

package app.vyta.ui.diary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val NB = " "

class HouseholdTextTest {
    @Test
    fun abbreviationsNeverGetAMultiplicationSign() {
        assertEquals("1${NB}шт", HouseholdText.quantity(1.0, "шт", "1"))
        assertEquals("2${NB}шт", HouseholdText.quantity(2.0, "шт", "2"))
        assertEquals("0,5${NB}ч.${NB}л.", HouseholdText.quantity(0.5, "ч. л.", "0,5"))
        assertEquals("3${NB}ст.${NB}л.", HouseholdText.quantity(3.0, "ст. л.", "3"))
        assertEquals("250${NB}мл", HouseholdText.quantity(250.0, "мл", "250"))
    }

    @Test
    fun namedUnitsReadOneThenMultiplication() {
        assertEquals("1${NB}стаканчик", HouseholdText.quantity(1.0, "стаканчик", "1"))
        assertEquals("стаканчик$NB×${NB}2", HouseholdText.quantity(2.0, "стаканчик", "2"))
        assertEquals("упаковка$NB×${NB}5,5", HouseholdText.quantity(5.5, "упаковка", "5,5"))
    }

    @Test
    fun theStepperSuffixFollowsTheSamePattern() {
        assertEquals("шт", HouseholdText.suffix("шт"))
        assertEquals("ст.${NB}л.", HouseholdText.suffix("ст. л."))
        assertEquals("×${NB}стаканчик", HouseholdText.suffix("стаканчик"))
    }

    @Test
    fun abbreviationDetection() {
        assertTrue(HouseholdText.isAbbreviation("Шт"))
        assertFalse(HouseholdText.isAbbreviation("упаковка"))
    }
}

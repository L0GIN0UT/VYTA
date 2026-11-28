package app.vyta.shared.diary

import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.Nutrients
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DefaultMealSlotTest {
    private fun at(hour: Int, minute: Int = 0) = DefaultMealSlot.forMinuteOfDay(hour * 60 + minute)

    @Test
    fun picksSlotByTimeOfDay() {
        assertEquals(MealSlotKeys.BREAKFAST, at(7))
        assertEquals(MealSlotKeys.LUNCH, at(13))
        assertEquals(MealSlotKeys.DINNER, at(19, 30))
        assertEquals(MealSlotKeys.SNACK, at(16))
    }

    @Test
    fun boundariesAreStartInclusiveEndExclusive() {
        assertEquals(MealSlotKeys.SNACK, at(3, 59))
        assertEquals(MealSlotKeys.BREAKFAST, at(4))
        assertEquals(MealSlotKeys.BREAKFAST, at(10, 59))
        assertEquals(MealSlotKeys.LUNCH, at(11))
        assertEquals(MealSlotKeys.LUNCH, at(14, 59))
        assertEquals(MealSlotKeys.SNACK, at(15))
        assertEquals(MealSlotKeys.SNACK, at(17, 59))
        assertEquals(MealSlotKeys.DINNER, at(18))
        assertEquals(MealSlotKeys.DINNER, at(21, 59))
        assertEquals(MealSlotKeys.SNACK, at(22))
        assertEquals(MealSlotKeys.SNACK, at(0))
    }

    @Test
    fun hasFourDefaultsInOrder() {
        assertEquals(
            listOf("Завтрак", "Обед", "Ужин", "Перекус"),
            DefaultMealSlot.defaults.sortedBy { it.sortOrder }.map { it.name },
        )
    }
}

class EnumFallbackTest {
    @Test
    fun unknownDbValuesMapToSafeFallbacksInsteadOfThrowing() {
        assertEquals(EntryStatus.DRAFT, EntryStatus.fromDb("from-the-future"))
        assertEquals(FoodStatus.HIDDEN, FoodStatus.fromDb("x"))
        assertEquals(FoodSource.USER, FoodSource.fromDb("x"))
        assertEquals(EntryStatus.CONFIRMED, EntryStatus.fromDb("confirmed"))
    }
}

class DayTotalsTest {
    private fun entry(
        status: EntryStatus,
        snapshot: Nutrients,
        id: String,
    ) = DiaryEntry(
        id = id,
        date = LocalDate(2026, 1, 1),
        mealSlot = MealSlotKeys.LUNCH,
        foodId = "f",
        recipeId = null,
        grams = 100.0,
        unitId = null,
        snapshot = snapshot,
        status = status,
        createdAt = 0,
        updatedAt = 0,
    )

    private val plain = Nutrients(100.0, 1.0, 1.0, 1.0)

    @Test
    fun excludesDraftsAndRecognizing() {
        val totals =
            DayTotals.of(
                listOf(
                    entry(EntryStatus.CONFIRMED, plain, "a"),
                    entry(EntryStatus.CONFIRMED, plain.copy(kcal = 50.0), "b"),
                    entry(EntryStatus.DRAFT, plain.copy(kcal = 999.0), "c"),
                    entry(EntryStatus.RECOGNIZING, plain.copy(kcal = 777.0), "d"),
                ),
            )
        assertEquals(150.0, totals.kcal)
        assertEquals(2, totals.confirmedCount)
    }

    @Test
    fun optionalNutrientsReportCompleteness() {
        val totals =
            DayTotals.of(
                listOf(
                    entry(EntryStatus.CONFIRMED, plain.copy(fiber = 3.0), "a"),
                    entry(EntryStatus.CONFIRMED, plain, "b"),
                    entry(EntryStatus.CONFIRMED, plain, "c"),
                    entry(EntryStatus.DRAFT, plain.copy(fiber = 100.0), "d"),
                ),
            )
        assertEquals(3.0, totals.fiber.sum)
        assertEquals(1, totals.fiber.known)
        assertEquals(2, totals.fiber.unknown)
        assertFalse(totals.fiber.isComplete)
        assertNull(totals.fiber.exactOrNull)
        assertEquals(3, totals.salt.unknown)
    }
}

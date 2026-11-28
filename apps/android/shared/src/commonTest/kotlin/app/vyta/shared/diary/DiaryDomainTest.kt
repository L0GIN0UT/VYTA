package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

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

class DayTotalsTest {
    private fun entry(status: EntryStatus, kcal: Double) =
        DiaryEntry(
            id = "e$kcal$status",
            date = LocalDate(2026, 1, 1),
            mealSlot = MealSlotKeys.LUNCH,
            foodId = "f",
            recipeId = null,
            grams = 100.0,
            unitId = null,
            snapshot = Nutrients(kcal, 0.0, 0.0, 0.0),
            status = status,
            createdAt = 0,
            updatedAt = 0,
        )

    @Test
    fun excludesDraftsAndRecognizing() {
        val totals =
            DayTotals.of(
                listOf(
                    entry(EntryStatus.CONFIRMED, 100.0),
                    entry(EntryStatus.CONFIRMED, 50.0),
                    entry(EntryStatus.DRAFT, 999.0),
                    entry(EntryStatus.RECOGNIZING, 777.0),
                ),
            )
        assertEquals(150.0, totals.nutrients.kcal)
        assertEquals(2, totals.confirmedCount)
    }
}

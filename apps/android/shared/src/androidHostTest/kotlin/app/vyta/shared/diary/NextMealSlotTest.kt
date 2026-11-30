package app.vyta.shared.diary

import kotlin.test.Test
import kotlin.test.assertEquals

private fun at(hour: Int, minute: Int = 0) = hour * 60 + minute

class NextMealSlotTest {
    private val slots = DefaultMealSlot.defaults

    private fun suggest(
        minute: Int,
        vararg filled: String,
        list: List<MealSlot> = slots,
    ) = NextMealSlot.suggest(list, filled.toSet(), minute)

    @Test
    fun morningWithNothingLoggedIsBreakfast() = assertEquals(MealSlotKeys.BREAKFAST, suggest(at(8, 30)))

    @Test
    fun afterBreakfastTheNextEmptyMealByTimeIsLunch() =
        assertEquals(MealSlotKeys.LUNCH, suggest(at(13, 15), MealSlotKeys.BREAKFAST))

    @Test
    fun anEmptyLunchThatIsPastItsHourGivesWayToTheNextOneAhead() =
        assertEquals(MealSlotKeys.SNACK, suggest(at(14, 50), MealSlotKeys.BREAKFAST))

    @Test
    fun lateEveningPicksTheLatestEmptyMealInsteadOfAnEarlyOne() =
        assertEquals(
            MealSlotKeys.SNACK,
            suggest(at(21, 30), MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH, MealSlotKeys.DINNER),
        )

    @Test
    fun whenEverythingIsFilledTheTimeOfDayDecides() =
        assertEquals(
            MealSlotKeys.DINNER,
            suggest(
                at(19, 0),
                MealSlotKeys.BREAKFAST,
                MealSlotKeys.LUNCH,
                MealSlotKeys.DINNER,
                MealSlotKeys.SNACK,
            ),
        )

    @Test
    fun hiddenSlotsAreNeverSuggested() {
        val withoutLunch = slots.map { if (it.key == MealSlotKeys.LUNCH) it.copy(hidden = true) else it }
        assertEquals(MealSlotKeys.SNACK, suggest(at(12, 0), MealSlotKeys.BREAKFAST, list = withoutLunch))
    }

    @Test
    fun noSlotsAtAllFallsBackToTheTimeOfDay() =
        assertEquals(MealSlotKeys.LUNCH, NextMealSlot.suggest(emptyList(), emptySet(), at(12, 0)))
}

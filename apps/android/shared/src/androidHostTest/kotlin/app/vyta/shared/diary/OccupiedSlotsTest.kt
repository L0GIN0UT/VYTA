package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import kotlin.test.Test
import kotlin.test.assertEquals

class OccupiedSlotsTest : DbTest() {
    private fun entry(
        id: String,
        slot: String,
        status: EntryStatus,
        foodId: String?,
        snapshot: Nutrients?,
    ) = DiaryEntry(id, DAY, slot, foodId, null, 100.0, null, snapshot, status, env.clock.millis, env.clock.millis)

    @Test
    fun aMealWithOnlyAPhotoDraftCountsAsOccupied() {
        val day =
            DiaryDay(
                DAY,
                listOf(
                    entry("a", MealSlotKeys.BREAKFAST, EntryStatus.CONFIRMED, null, Nutrients(1.0, 0.0, 0.0, 0.0)),
                    entry("b", MealSlotKeys.LUNCH, EntryStatus.DRAFT, null, null),
                    entry("c", MealSlotKeys.DINNER, EntryStatus.RECOGNIZING, null, null),
                ),
                emptyList(),
                completed = false,
            )

        assertEquals(
            setOf(MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH, MealSlotKeys.DINNER),
            day.occupiedSlotKeys(),
        )
    }
}

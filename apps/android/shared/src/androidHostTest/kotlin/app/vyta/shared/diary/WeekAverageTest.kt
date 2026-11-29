package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.GoalsConfig
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WeekAverageTest : DbTest() {
    private val weekAverage get() = ComputeWeekAverage(env.diary, GoalsConfig())

    /** A food of exactly 1 kcal per gram, so the grams logged are the kcal of the entry. */
    private suspend fun log(daysAgo: Int, kcal: Double) {
        val food = food(name = "Тест", per100 = Nutrients(100.0, 0.0, 0.0, 0.0))
        add(food.id, kcal, DAY.minus(daysAgo, DateTimeUnit.DAY))
    }

    @Test
    fun averagesOnlyTheCompleteDaysOfTheLastSevenDays() =
        runTest {
            log(0, 2400.0)
            log(1, 2000.0)
            log(2, 2200.0)
            log(3, 400.0) // barely logged: not an eating day, must not drag the average down
            log(8, 3000.0) // outside the window

            assertEquals(WeekAverage(averageKcal = 2200, days = 3), weekAverage(DAY))
        }

    @Test
    fun tooFewCompleteDaysGiveNoAverage() =
        runTest {
            log(0, 2400.0)
            log(1, 2000.0)

            assertNull(weekAverage(DAY))
        }

    @Test
    fun draftsDoNotCountTowardsTheAverage() =
        runTest {
            log(0, 2400.0)
            log(1, 2000.0)
            log(2, 2200.0)
            env.diary.insert(
                listOf(
                    DiaryEntry(
                        id = "draft",
                        date = DAY.minus(3, DateTimeUnit.DAY),
                        mealSlot = MealSlotKeys.LUNCH,
                        foodId = null,
                        recipeId = null,
                        grams = 300.0,
                        unitId = null,
                        snapshot = Nutrients(1900.0, 0.0, 0.0, 0.0),
                        status = EntryStatus.DRAFT,
                        createdAt = 1L,
                        updatedAt = 1L,
                    ),
                ),
            )

            assertEquals(WeekAverage(2200, 3), weekAverage(DAY))
        }
}

package app.vyta.shared.db

import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.TestEnv
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: a fresh install that logs in for the first time (outcome ADOPTED) used to have no meal slots,
 * so the first diary entry failed. Deliberately does NOT extend DbTest, which pre-seeds the slots.
 */
class FreshInstallTest {
    private val env = TestEnv()

    @AfterTest
    fun close() = env.close()

    @Test
    fun firstLoginOnAFreshInstallSeedsTheFourDefaultSlots() =
        runTest {
            assertEquals(LoginDataOutcome.ADOPTED, env.guard.onLogin("user-a"))

            assertEquals(
                4,
                env.slots
                    .observeSlots()
                    .first()
                    .size,
            )
        }

    @Test
    fun firstEntryToLunchSucceedsRightAfterTheFirstLogin() =
        runTest {
            env.guard.onLogin("user-a")
            val manual = ManualFoodInput(name = "Овсянка", per100 = Nutrients(370.0, 13.0, 7.0, 60.0))
            val food = env.saveFood(manual).successOrFail().food

            val request =
                AddEntryRequest(DbTest.DAY, MealSlotKeys.LUNCH, EntryTarget.OfFood(food.id), Portion.Grams(100.0))
            val entry = env.addEntry(request).successOrFail()

            assertEquals(MealSlotKeys.LUNCH, entry.mealSlot)
        }

    @Test
    fun adoptedLoginKeepsSlotsThatWereAlreadySeeded() =
        runTest {
            env.slots.ensureDefaults()

            env.guard.onLogin("user-a")

            assertEquals(
                4,
                env.slots
                    .observeSlots()
                    .first()
                    .size,
            )
        }
}

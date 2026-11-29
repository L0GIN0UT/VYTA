@file:Suppress("MagicNumber")

package app.vyta.shared.diary

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.food.Limits
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MealSlotGateTest : DbTest() {
    private fun error(result: DomainResult<*>) = (result as DomainResult.Failure).error

    private suspend fun allFour(): List<DomainResult<*>> =
        listOf(
            RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, "Обед дома"),
            SetMealSlotHidden(env.slots, env.gate)(MealSlotKeys.LUNCH, true),
            AddMealSlot(env.slots, env.gate)("Ночной", 60),
            ReorderMealSlots(env.slots, env.gate)(listOf(MealSlotKeys.SNACK)),
        )

    @Test
    fun withoutAnOwnerEditsAreAllowed() =
        runTest {
            allFour().forEach { assertEquals(true, it is DomainResult.Success<*>) }
        }

    @Test
    fun withAnOwnerAndNoCompletedInitialPullEveryEditIsBlockedAndWritesNothing() =
        runTest {
            env.guard.onLogin("user-1")

            allFour().forEach { assertEquals(DomainError.SyncPending, error(it)) }

            assertEquals(0, env.outbox().size)
            assertEquals("Обед", env.slots.get(MealSlotKeys.LUNCH)?.name)
        }

    @Test
    fun afterTheInitialPullEditsWork() =
        runTest {
            env.guard.onLogin("user-1")
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")

            allFour().forEach { assertEquals(true, it is DomainResult.Success<*>) }
        }

    @Test
    fun switchingAccountsResetsTheGate() =
        runTest {
            env.guard.onLogin("user-1")
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")
            env.guard.onLogin("user-2")

            assertEquals(DomainError.SyncPending, error(RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, "x")))
        }

    @Test
    fun slotNamesAreLimitedToOneHundredCharacters() =
        runTest {
            val long = "я".repeat(Limits.MAX_MEAL_SLOT_NAME_LENGTH + 1)
            assertEquals(
                DomainError.Invalid("name"),
                error(RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, long)),
            )
            assertEquals(DomainError.Invalid("name"), error(AddMealSlot(env.slots, env.gate)(long, 60)))
            val exact = "я".repeat(Limits.MAX_MEAL_SLOT_NAME_LENGTH)
            assertEquals(
                true,
                RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, exact) is DomainResult.Success<*>,
            )
        }
}

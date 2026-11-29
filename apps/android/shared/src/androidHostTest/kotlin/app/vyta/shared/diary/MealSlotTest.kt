@file:Suppress("MagicNumber")

package app.vyta.shared.diary

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MealSlotTest : DbTest() {
    private fun failure(result: DomainResult<*>): DomainError = (result as DomainResult.Failure).error

    private fun seedTimestamps(): List<Long> =
        env.database.mealSlotQueries
            .selectSlots()
            .executeAsList()
            .map { it.updated_at }

    @Test
    fun seedsFourDefaultsOnceWithoutOutboxOpsAndWithUpdatedAtZero() =
        runTest {
            env.slots.ensureDefaults()
            env.slots.ensureDefaults()
            assertEquals(0, env.outbox().size)
            assertEquals(
                listOf("Завтрак", "Обед", "Ужин", "Перекус"),
                env.slots
                    .observeSlots()
                    .first()
                    .map { it.name },
            )
            assertEquals(listOf(0L, 0L, 0L, 0L), seedTimestamps())
        }

    @Test
    fun anyPulledTimestampBeatsTheSeedUnderLastWriteWins() =
        runTest {
            // LWW rule of the sync engine: apply remote iff remote.updated_at > local.updated_at.
            val local =
                env.database.mealSlotQueries
                    .selectSlot(MealSlotKeys.LUNCH)
                    .executeAsOne()
                    .updated_at
            assertTrue(1L > local)
        }

    @Test
    fun renameHideReorderAddGoThroughUseCasesAndOutbox() =
        runTest {
            RenameMealSlot(env.slots, env.gate)(MealSlotKeys.SNACK, " Полдник ").successOrFail()
            SetMealSlotHidden(env.slots, env.gate)(MealSlotKeys.LUNCH, true).successOrFail()
            val custom = AddMealSlot(env.slots, env.gate)("Ночной", 23 * 60).successOrFail()
            ReorderMealSlots(env.slots, env.gate)(listOf(custom.key, MealSlotKeys.BREAKFAST)).successOrFail()

            val slots = env.slots.observeSlots().first()
            assertEquals(custom.key, slots.first().key)
            assertEquals("Полдник", slots.first { it.key == MealSlotKeys.SNACK }.name)
            assertTrue(slots.first { it.key == MealSlotKeys.LUNCH }.hidden)
            assertTrue(env.outbox().all { it.entity == "meal_slot" })
            assertTrue(env.outbox().isNotEmpty())
        }

    @Test
    fun renameBumpsPastTheSeedTimestamp() =
        runTest {
            RenameMealSlot(env.slots, env.gate)(MealSlotKeys.SNACK, "Полдник").successOrFail()
            val updated =
                env.database.mealSlotQueries
                    .selectSlot(MealSlotKeys.SNACK)
                    .executeAsOne()
                    .updated_at
            assertTrue(updated > 0)
        }

    @Test
    fun useCasesValidateInput() =
        runTest {
            assertEquals(
                DomainError.Invalid("name"),
                failure(RenameMealSlot(env.slots, env.gate)(MealSlotKeys.LUNCH, "  ")),
            )
            assertEquals(
                DomainError.NotFound("meal_slot", "x"),
                failure(RenameMealSlot(env.slots, env.gate)("x", "Имя")),
            )
            assertEquals(
                DomainError.NotFound("meal_slot", "x"),
                failure(SetMealSlotHidden(env.slots, env.gate)("x", true)),
            )
            assertEquals(DomainError.Invalid("name"), failure(AddMealSlot(env.slots, env.gate)("", 60)))
            assertEquals(DomainError.Invalid("defaultMinute"), failure(AddMealSlot(env.slots, env.gate)("x", 1440)))
            assertEquals(DomainError.Invalid("defaultMinute"), failure(AddMealSlot(env.slots, env.gate)("x", -1)))
            AddMealSlot(env.slots, env.gate)("x", 0).successOrFail()
            AddMealSlot(env.slots, env.gate)("y", 1439).successOrFail()
            assertEquals(DomainError.Invalid("keys"), failure(ReorderMealSlots(env.slots, env.gate)(listOf("a", "a"))))
            assertFalse(env.slots.rename("missing", "x"))
        }
}

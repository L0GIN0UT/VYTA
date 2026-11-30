package app.vyta.shared.presentation

import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.diary.AddMealSlot
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.RenameMealSlot
import app.vyta.shared.diary.ReorderMealSlots
import app.vyta.shared.diary.SetMealSlotHidden
import app.vyta.shared.presentation.profile.MealSlotProblem
import app.vyta.shared.presentation.profile.MealSlotsEvent
import app.vyta.shared.presentation.profile.MealSlotsSettingsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MealSlotsSettingsViewModelTest : DbTest() {
    private fun vm() =
        MealSlotsSettingsViewModel(
            env.slots,
            RenameMealSlot(env.slots, env.gate),
            ReorderMealSlots(env.slots, env.gate),
            SetMealSlotHidden(env.slots, env.gate),
            AddMealSlot(env.slots, env.gate),
        )

    private fun MealSlotsSettingsViewModel.keys() = state.value.rows.map { it.key }

    @Test
    fun listsAllSlotsInOrderWithMoveLimits() =
        runVmTest {
            val vm = vm()
            assertEquals(
                listOf(MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH, MealSlotKeys.DINNER, MealSlotKeys.SNACK),
                vm.keys(),
            )
            assertFalse(
                vm.state.value.rows
                    .first()
                    .canMoveUp,
            )
            assertFalse(
                vm.state.value.rows
                    .last()
                    .canMoveDown,
            )
        }

    @Test
    fun movingDownAndUpReordersAndWritesToTheOutbox() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.MoveDown(MealSlotKeys.BREAKFAST))
            assertEquals(MealSlotKeys.LUNCH, vm.keys().first())
            assertEquals(MealSlotKeys.BREAKFAST, vm.keys()[1])
            vm.onEvent(MealSlotsEvent.MoveUp(MealSlotKeys.SNACK))
            assertEquals(MealSlotKeys.SNACK, vm.keys()[2])
            assertTrue(env.outbox().isNotEmpty())
        }

    @Test
    fun droppingARowOnASlotMovesItThereAndWritesOnce() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.MoveTo(MealSlotKeys.BREAKFAST, 2))
            assertEquals(
                listOf(MealSlotKeys.LUNCH, MealSlotKeys.DINNER, MealSlotKeys.BREAKFAST, MealSlotKeys.SNACK),
                vm.keys(),
            )
            assertTrue(env.outbox().isNotEmpty())
        }

    @Test
    fun droppingARowOnItsOwnSlotOrOutsideTheListDoesNothing() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.MoveTo(MealSlotKeys.LUNCH, 1))
            vm.onEvent(MealSlotsEvent.MoveTo(MealSlotKeys.LUNCH, 9))
            assertEquals(0, env.outbox().size)
        }

    @Test
    fun moveAtTheEdgeDoesNothing() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.MoveUp(MealSlotKeys.BREAKFAST))
            vm.onEvent(MealSlotsEvent.MoveDown(MealSlotKeys.SNACK))
            assertEquals(0, env.outbox().size)
        }

    @Test
    fun renameTrimsAndRejectsLongOrBlankNames() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "  Обед дома "))
            assertEquals(
                "Обед дома",
                vm.state.value.rows
                    .first { it.key == MealSlotKeys.LUNCH }
                    .name,
            )
            assertNull(vm.state.value.problem)

            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "а".repeat(31)))
            assertEquals(MealSlotProblem.NAME_INVALID, vm.state.value.problem)
            assertEquals(
                "Обед дома",
                vm.state.value.rows
                    .first { it.key == MealSlotKeys.LUNCH }
                    .name,
            )

            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "а".repeat(30)))
            assertNull(vm.state.value.problem)
            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "   "))
            assertEquals(MealSlotProblem.NAME_INVALID, vm.state.value.problem)
        }

    @Test
    fun hidingKeepsTheRowAndTheLastVisibleOneCannotBeHidden() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.SetHidden(MealSlotKeys.SNACK, true))
            assertTrue(
                vm.state.value.rows
                    .first { it.key == MealSlotKeys.SNACK }
                    .hidden,
            )
            assertEquals(4, vm.state.value.rows.size)

            listOf(MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH, MealSlotKeys.DINNER).forEach {
                vm.onEvent(MealSlotsEvent.SetHidden(it, true))
            }
            assertEquals(
                1,
                vm.state.value.rows
                    .count { !it.hidden },
            )
            assertFalse(
                vm.state.value.rows
                    .first { !it.hidden }
                    .canHide,
            )

            vm.onEvent(MealSlotsEvent.SetHidden(MealSlotKeys.SNACK, false))
            assertEquals(
                2,
                vm.state.value.rows
                    .count { !it.hidden },
            )
        }

    @Test
    fun addAppendsASlotAtTheEnd() =
        runVmTest {
            val vm = vm()
            vm.onEvent(MealSlotsEvent.Add("Поздний ужин"))
            assertEquals(
                "Поздний ужин",
                vm.state.value.rows
                    .last()
                    .name,
            )
            assertEquals(5, vm.state.value.rows.size)
        }

    @Test
    fun editsWaitForTheFirstSyncOnAFreshInstall() =
        runVmTest {
            env.guard.onLogin("user-1")
            val vm = vm()
            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "Обед дома"))
            assertEquals(MealSlotProblem.SYNC_PENDING, vm.state.value.problem)
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")
            vm.onEvent(MealSlotsEvent.Rename(MealSlotKeys.LUNCH, "Обед дома"))
            assertNull(vm.state.value.problem)
        }
}

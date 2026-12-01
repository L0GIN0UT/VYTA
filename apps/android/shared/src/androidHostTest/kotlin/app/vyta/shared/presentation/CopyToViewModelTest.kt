package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.presentation.diary.CopyNote
import app.vyta.shared.presentation.diary.CopyToArgs
import app.vyta.shared.presentation.diary.CopyToEffect
import app.vyta.shared.presentation.diary.CopyToEvent
import app.vyta.shared.presentation.diary.CopyToUiState
import app.vyta.shared.presentation.diary.CopyToViewModel
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CopyToViewModelTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(slotKey: String?): CopyToViewModel {
        val vm = CopyToViewModel(CopyToArgs(DAY, slotKey), env.diary, env.slots, env.copy, messages, env.clock)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private suspend fun CopyToViewModel.loaded(): CopyToUiState = state.first { it.sourceCount > 0 }

    @Test
    fun aDayCopiesToTomorrowByDefaultAndSaysWhatItHolds() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 100.0, DAY, MealSlotKeys.DINNER)
            val vm = viewModel(null)

            val state = vm.loaded()

            assertEquals(LocalDate(2026, 3, 11), state.target)
            assertEquals(2, state.sourceCount, "two meals")
            assertEquals(740, state.sourceKcal)
            assertEquals(CopyNote.Empty(LocalDate(2026, 3, 11)), state.note)
        }

    @Test
    fun aTargetDayThatHasEntriesShowsTheTotalAfterCopying() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 100.0, YESTERDAY, MealSlotKeys.LUNCH)
            val vm = viewModel(null)
            vm.loaded()

            vm.onEvent(CopyToEvent.PickDate(YESTERDAY))
            runCurrent()

            val note = assertIs<CopyNote.Existing>(vm.state.value.note)
            assertEquals(370, note.existingKcal)
            assertEquals(740, note.totalKcal)
            assertTrue(YESTERDAY in vm.state.value.daysWithEntries)
        }

    @Test
    fun aDayCannotBeCopiedOntoItself() =
        runTest {
            add(food().id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            val vm = viewModel(null)
            assertTrue(vm.loaded().canCopy)

            vm.onEvent(CopyToEvent.PickDate(DAY))
            runCurrent()

            assertFalse(vm.state.value.canCopy)
            vm.onEvent(CopyToEvent.Confirm)
            runCurrent()
            assertEquals(1, env.diary.entries(DAY).size, "nothing was duplicated")
        }

    @Test
    fun aMealCannotBeCopiedIntoItsOwnSlotOfTheSameDayButCanIntoAnother() =
        runTest {
            add(food().id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            val vm = viewModel(MealSlotKeys.BREAKFAST)
            vm.loaded()

            vm.onEvent(CopyToEvent.PickDate(DAY))
            runCurrent()
            assertFalse(vm.state.value.canCopy, "same day, same meal")

            vm.onEvent(CopyToEvent.PickSlot(MealSlotKeys.SNACK))
            runCurrent()
            assertTrue(vm.state.value.canCopy, "same day, another meal")
        }

    @Test
    fun confirmingCopiesTheDayIntoTheSameMealsAndLeavesTheSource() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 150.0, DAY, MealSlotKeys.DINNER)
            val vm = viewModel(null)
            vm.loaded()

            vm.effects.test {
                vm.onEvent(CopyToEvent.Confirm)
                vm.onEvent(CopyToEvent.Confirm) // a second tap must not copy twice

                assertEquals(CopyToEffect.Done, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            val tomorrow = LocalDate(2026, 3, 11)
            assertEquals(1, env.diary.entries(tomorrow, MealSlotKeys.BREAKFAST).size)
            assertEquals(1, env.diary.entries(tomorrow, MealSlotKeys.DINNER).size)
            assertEquals(2, env.diary.entries(DAY).size)
        }

    @Test
    fun aMealCopiesIntoTheMealPickedForTheTarget() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            val vm = viewModel(MealSlotKeys.BREAKFAST)
            vm.loaded()
            assertEquals("Завтрак", vm.state.value.sourceMealName)

            vm.onEvent(CopyToEvent.PickSlot(MealSlotKeys.SNACK))
            vm.effects.test {
                vm.onEvent(CopyToEvent.Confirm)
                assertEquals(CopyToEffect.Done, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(1, env.diary.entries(LocalDate(2026, 3, 11), MealSlotKeys.SNACK).size)
            assertEquals(0, env.diary.entries(LocalDate(2026, 3, 11), MealSlotKeys.BREAKFAST).size)
        }

    @Test
    fun nothingToCopyCannotBeConfirmed() =
        runTest {
            val vm = viewModel(null)
            assertEquals(false, vm.state.value.canCopy)
        }
}

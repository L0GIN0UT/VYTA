package app.vyta.shared.presentation.profile

import app.cash.turbine.test
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.goal.InMemoryProfiles
import app.vyta.shared.presentation.goal.seedExample
import app.vyta.shared.presentation.runVmTest
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.WaterGoal
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ProteinSheetViewModelTest {
    private val clock = ManualClock()
    private val profiles = InMemoryProfiles()
    private val ids = IdGenerator { "019ab697-e80a-7aa0-8aa0-5f0000000009" }

    private fun vm() = ProteinSheetViewModel(profiles, SavePlan(profiles, clock, ids), clock)

    @Test
    fun startsAtTheStoredSettingWithNothingToSave() =
        runVmTest {
            profiles.seedExample(clock)
            val state = vm().state.value
            assertEquals(18, state.tenths)
            assertFalse(state.changed)
            assertFalse(state.canSave)
            assertEquals(0, state.effect?.deltaProteinG)
            assertEquals(profiles.plan.value?.validFrom, state.weightRecordedOn)
            assertNotNull(state.weightRecordedOn)
        }

    @Test
    fun moreProteinMeansFewerCarbsAndTheSameNorm() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(ProteinSheetEvent.More)
            val effect = assertNotNull(vm.state.value.effect)
            assertEquals(19, vm.state.value.tenths)
            // 0.1 g per kg of 78.4 kg is about 8 g of protein, paid for by about 8 g of carbs.
            assertEquals(8, effect.deltaProteinG)
            assertEquals(-8, effect.deltaCarbG)
            assertEquals(2150, effect.kcal)
            assertTrue(vm.state.value.canSave)
        }

    @Test
    fun theStepperStopsAtTheBounds() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            repeat(20) { vm.onEvent(ProteinSheetEvent.More) }
            assertEquals(24, vm.state.value.tenths)
            assertFalse(vm.state.value.canIncrease)
            repeat(20) { vm.onEvent(ProteinSheetEvent.Less) }
            assertEquals(12, vm.state.value.tenths)
            assertFalse(vm.state.value.canDecrease)
        }

    @Test
    fun savingStoresThePlanWithTheNewSettingAndKeepsTheRest() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(ProteinSheetEvent.More)
            vm.effects.test {
                vm.onEvent(ProteinSheetEvent.Save)
                assertEquals(SheetEffect.Close, awaitItem())
            }
            val saved = assertNotNull(profiles.plan.value)
            assertEquals(1.9, saved.macros.proteinGPerKg)
            assertEquals(2150, saved.kcalTarget)
            assertEquals(-0.5, saved.rateKgPerWeek)
            assertEquals(72.0, saved.targetWeightKg)
        }

    @Test
    fun withoutAPlanTheSheetHasNothingToDo() =
        runVmTest {
            val vm = vm()
            assertTrue(vm.state.value.missing)
            vm.onEvent(ProteinSheetEvent.Save)
            assertEquals(0, profiles.saves)
        }
}

class WaterSheetViewModelTest {
    @Test
    fun stepsInGlassesWithinTheBoundsAndSaves() =
        runVmTest {
            val settings = InMemorySettingsStore()
            val vm = WaterSheetViewModel(settings)
            assertEquals(2000, vm.state.value.goalMl)
            assertEquals(8, vm.state.value.glasses)
            vm.onEvent(WaterSheetEvent.More)
            assertEquals(2250, vm.state.value.goalMl)
            repeat(30) { vm.onEvent(WaterSheetEvent.More) }
            assertEquals(WaterGoal.MAX_ML, vm.state.value.goalMl)
            assertFalse(vm.state.value.canIncrease)
            vm.onEvent(WaterSheetEvent.Less)
            vm.effects.test {
                vm.onEvent(WaterSheetEvent.Save)
                assertEquals(SheetEffect.Close, awaitItem())
            }
            assertEquals(4750, settings.settings.first().waterGoalMl)
        }

    @Test
    fun theGoalIsNotSteppedOrSavedBeforeItHasBeenRead() =
        runVmTest {
            assertFalse(WaterSheetUiState().canIncrease)
            assertFalse(WaterSheetUiState().canDecrease)
            assertFalse(WaterSheetUiState(goalMl = 3000).changed)
            assertTrue(WaterSheetUiState(loading = false, goalMl = 3000).changed)
        }

    @Test
    fun unchangedGoalIsNotSaved() =
        runVmTest {
            val settings = InMemorySettingsStore()
            val vm = WaterSheetViewModel(settings)
            vm.effects.test {
                vm.onEvent(WaterSheetEvent.Save)
                expectNoEvents()
            }
        }
}

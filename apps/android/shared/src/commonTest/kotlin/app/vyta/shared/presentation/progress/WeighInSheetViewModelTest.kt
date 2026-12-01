@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.progress

import app.cash.turbine.test
import app.vyta.shared.common.MutableClock
import app.vyta.shared.goals.ObserveProfile
import app.vyta.shared.presentation.installTestMain
import app.vyta.shared.presentation.removeTestMain
import app.vyta.shared.weight.DeleteWeight
import app.vyta.shared.weight.LogWeight
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.WeightEntry
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeighInSheetViewModelTest {
    private val clock = MutableClock()
    private val goals = FakeGoals()
    private val weights = FakeWeights(clock)

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun vm(date: LocalDate? = null) =
        WeighInSheetViewModel(
            date,
            ObserveWeights(weights),
            ObserveProfile(goals),
            LogWeight(weights, clock),
            DeleteWeight(weights),
            clock,
        )

    private fun WeighInSheetViewModel.type(text: String) =
        onEvent(WeighInEvent.Typed(text.replace(',', '.').toDouble()))

    // ---- prefill ----

    @Test
    fun theFirstWeighInSuggestsTheProfileWeightAndSavesNothing() =
        runTest {
            goals.profile.value = aProfile(80.5)

            val state = vm().state.value

            assertEquals(80.5, state.weightKg)
            assertEquals(WeightPrefill.PROFILE, state.prefill)
            assertEquals(TrendConsequence.Starts(80.5), state.consequence)
            assertEquals(0, weights.upserts)
        }

    @Test
    fun otherwiseTheLastWeighInIsTheStartingPoint() =
        runTest {
            goals.profile.value = aProfile(80.5)
            weights.seed(day(-5) to 79.0, day(-2) to 78.6)

            val state = vm().state.value

            assertEquals(78.6, state.weightKg)
            assertEquals(WeightPrefill.LAST_WEIGH_IN, state.prefill)
        }

    @Test
    fun aDayThatHasAValueOpensWithThatValueAsAnEdit() =
        runTest {
            weights.seed(day(-5) to 79.0, day(-2) to 78.6)

            val state = vm(day(-5)).state.value

            assertEquals(79.0, state.weightKg)
            assertEquals(WeightPrefill.EXISTING, state.prefill)
            assertTrue(state.isEdit)
            assertEquals(SecondaryLine.Replaces(79.0), state.secondary)
        }

    @Test
    fun withNothingToSuggestTheUserHasToTypeTheNumber() =
        runTest {
            val vm = vm()

            assertEquals(WeightPrefill.NONE, vm.state.value.prefill)
            assertNull(vm.state.value.weightKg)
            assertFalse(vm.state.value.canSave)
            vm.onEvent(WeighInEvent.Increase)
            assertNull(vm.state.value.weightKg)

            vm.type("81,4")
            assertEquals(81.4, vm.state.value.weightKg)
            assertTrue(vm.state.value.canSave)
        }

    // ---- bounds and rounding ----

    @Test
    fun theStepperMovesByAHundredthOfAKilogramTenthsAndStopsAtTheBounds() =
        runTest {
            weights.seed(day(-1) to 30.1)
            val vm = vm()

            vm.onEvent(WeighInEvent.Decrease)
            assertEquals(30.0, vm.state.value.weightKg)
            assertFalse(vm.state.value.canDecrease)
            vm.onEvent(WeighInEvent.Decrease)
            assertEquals(30.0, vm.state.value.weightKg)

            vm.type("299.9")
            vm.onEvent(WeighInEvent.Increase)
            assertEquals(300.0, vm.state.value.weightKg)
            assertFalse(vm.state.value.canIncrease)
            vm.onEvent(WeighInEvent.Increase)
            assertEquals(300.0, vm.state.value.weightKg)
        }

    @Test
    fun typedWeightsAreKeptInsideThirtyToThreeHundred() =
        runTest {
            weights.seed(day(-1) to 80.0)
            val vm = vm()

            vm.type("29,9")
            assertEquals(30.0, vm.state.value.weightKg)
            vm.type("300,1")
            assertEquals(300.0, vm.state.value.weightKg)
            vm.onEvent(WeighInEvent.Typed(Double.NaN))
            assertEquals(300.0, vm.state.value.weightKg, "a non-number changes nothing")
            assertTrue(vm.state.value.canSave)
        }

    @Test
    fun aTypedValueIsRoundedToATenthAndAcceptsCommaOrDot() =
        runTest {
            weights.seed(day(-1) to 80.0)
            val vm = vm()

            vm.type("81,26")
            assertEquals(81.3, vm.state.value.weightKg)
            vm.type("81.24")
            assertEquals(81.2, vm.state.value.weightKg)
        }

    // ---- date ----

    @Test
    fun theDateIsTodayYesterdayOrAnyPastDayButNeverTheFutureOrBefore2000() =
        runTest {
            val vm = vm()
            assertEquals(DateChoice.TODAY, vm.state.value.dateChoice)

            vm.onEvent(WeighInEvent.SelectYesterday)
            assertEquals(day(-1), vm.state.value.date)
            assertEquals(DateChoice.YESTERDAY, vm.state.value.dateChoice)

            vm.onEvent(WeighInEvent.PickDate(day(-30)))
            assertEquals(DateChoice.OTHER, vm.state.value.dateChoice)

            vm.onEvent(WeighInEvent.PickDate(day(1)))
            assertEquals(day(-30), vm.state.value.date)
            assertEquals(WeighInError.INVALID_DATE, vm.state.value.error)

            vm.onEvent(WeighInEvent.PickDate(LocalDate(1999, 12, 31)))
            assertEquals(day(-30), vm.state.value.date)

            vm.onEvent(WeighInEvent.PickDate(LocalDate(2000, 1, 1)))
            assertEquals(LocalDate(2000, 1, 1), vm.state.value.date)
            assertNull(vm.state.value.error)

            vm.onEvent(WeighInEvent.SelectToday)
            assertEquals(day(0), vm.state.value.date)
        }

    @Test
    fun aFutureStartDateFallsBackToToday() = runTest { assertEquals(day(0), vm(day(2)).state.value.date) }

    @Test
    fun changingTheDateReloadsTheValueOfThatDayUnlessTheUserAlreadyChangedTheNumber() =
        runTest {
            weights.seed(day(-1) to 79.0, day(0) to 80.0)
            val vm = vm()
            assertEquals(80.0, vm.state.value.weightKg)

            vm.onEvent(WeighInEvent.SelectYesterday)
            assertEquals(79.0, vm.state.value.weightKg)
            assertTrue(vm.state.value.isEdit)

            vm.onEvent(WeighInEvent.Increase)
            vm.onEvent(WeighInEvent.SelectToday)
            assertEquals(79.1, vm.state.value.weightKg)
            assertEquals(SecondaryLine.Replaces(80.0), vm.state.value.secondary)
        }

    // ---- consequence on the trend ----

    @Test
    fun theConsequenceNamesTheTrendMoveNotTheRawNumber() =
        runTest {
            // Daily weigh-ins at 80,0: the trend sits at 80,0; a 79,0 morning moves it by 0,1.
            weights.seed(*(1..20).map { day(-it) to 80.0 }.toTypedArray())
            val vm = vm()

            vm.type("79")

            assertEquals(TrendConsequence.Moves(80.0, 79.9), vm.state.value.consequence)
            assertEquals(SecondaryLine.DiffFromLast(-1.0, 80.0, day(-1)), vm.state.value.secondary)
        }

    @Test
    fun aWeightThatDoesNotMoveTheTrendAtDisplayPrecisionSaysSo() =
        runTest {
            weights.seed(*(1..20).map { day(-it) to 80.0 }.toTypedArray())
            val vm = vm()

            vm.type("80,4") // the trend moves by 0,04 kg: the same 80,0 at 0,1 precision

            assertEquals(TrendConsequence.Unchanged(80.0), vm.state.value.consequence)
        }

    // ---- saving ----

    @Test
    fun savingStoresTheWeightClosesTheSheetAndNamesTheReplacedValue() =
        runTest {
            weights.seed(day(0) to 80.4)
            val vm = vm()
            vm.type("80,2")
            assertEquals(SecondaryLine.Replaces(80.4), vm.state.value.secondary)

            vm.effects.test {
                vm.onEvent(WeighInEvent.Save)
                val saved = assertIs<WeighInEffect.Saved>(awaitItem())
                assertEquals(80.2, saved.entry.weightKg)
                assertEquals(80.4, saved.replacedKg)
            }
            assertEquals(listOf(80.2), weights.entries.value.map { it.weightKg })
        }

    @Test
    fun aFailedSaveKeepsTheSheetOpenWithAnError() =
        runTest {
            val vm = vm()
            vm.type("80")
            // The clock moves behind the sheet's date: the domain refuses a future day.
            clock.millis -= 3 * 86_400_000L

            vm.onEvent(WeighInEvent.Save)

            assertEquals(WeighInError.SAVE_FAILED, vm.state.value.error)
            assertFalse(vm.state.value.saving)
            assertEquals(0, weights.upserts)
        }

    @Test
    fun aJumpOverThreeKilogramsNeedsASecondConfirmation() =
        runTest {
            weights.seed(day(-1) to 80.0)
            val vm = vm()
            vm.type("83,1")

            vm.onEvent(WeighInEvent.Save)
            assertEquals(JumpWarning(80.0, 3.1), vm.state.value.jumpWarning)
            assertEquals(0, weights.upserts)

            vm.onEvent(WeighInEvent.DismissJump)
            assertNull(vm.state.value.jumpWarning)

            vm.effects.test {
                vm.onEvent(WeighInEvent.Save)
                vm.onEvent(WeighInEvent.ConfirmJump)
                assertIs<WeighInEffect.Saved>(awaitItem())
            }
            assertEquals(
                83.1,
                weights.entries.value
                    .last()
                    .weightKg,
            )
        }

    @Test
    fun exactlyThreeKilogramsSavesWithoutAsking() =
        runTest {
            weights.seed(day(-1) to 80.0)
            val vm = vm()
            vm.type("83")

            vm.effects.test {
                vm.onEvent(WeighInEvent.Save)
                assertIs<WeighInEffect.Saved>(awaitItem())
            }
            assertNull(vm.state.value.jumpWarning)
        }

    @Test
    fun aJumpIsMeasuredFromTheNearestEarlierWeighInOtherwiseTheNextOne() =
        runTest {
            weights.seed(day(-10) to 70.0, day(-1) to 80.0)
            val vm = vm(day(-5))
            vm.type("75")

            vm.onEvent(WeighInEvent.Save) // 5 kg from the earlier 70,0
            assertEquals(JumpWarning(70.0, 5.0), vm.state.value.jumpWarning)

            val before = vm(day(-20))
            before.type("76") // no earlier weigh-in: the next one (70,0 on day -10) is the reference
            before.onEvent(WeighInEvent.Save)
            assertEquals(JumpWarning(70.0, 6.0), before.state.value.jumpWarning)
        }

    @Test
    fun theFirstWeighInIsComparedWithTheProfileWeight() =
        runTest {
            goals.profile.value = aProfile(80.5)
            val vm = vm()
            vm.type("90")

            vm.onEvent(WeighInEvent.Save)

            assertEquals(JumpWarning(80.5, 9.5), vm.state.value.jumpWarning)
        }

    // ---- delete ----

    @Test
    fun deletingAnExistingDayRemovesItAndHandsOverTheExactOldValueForUndo() =
        runTest {
            weights.seed(day(-1) to 79.7, day(0) to 80.0)
            val vm = vm(day(-1))

            vm.effects.test {
                vm.onEvent(WeighInEvent.Delete)
                assertEquals(WeighInEffect.Deleted(WeighInUndo(day(-1), 79.7)), awaitItem())
            }
            assertEquals(listOf(day(0)), weights.entries.value.map { it.date })
        }

    @Test
    fun aSecondDeleteWhileTheFirstIsInFlightDoesNothingAndSaveIsOff() =
        runTest {
            weights.seed(day(-1) to 79.7)
            val vm = vm()
            vm.onEvent(WeighInEvent.SelectYesterday)
            vm.effects.test {
                vm.onEvent(WeighInEvent.Delete)
                assertTrue(vm.state.value.deleting)
                assertFalse(vm.state.value.canSave)
                vm.onEvent(WeighInEvent.Delete)
                assertEquals(WeighInEffect.Deleted(WeighInUndo(day(-1), 79.7)), awaitItem())
                expectNoEvents()
            }
        }

    @Test
    fun thereIsNothingToDeleteOnADayWithoutAWeighIn() =
        runTest {
            weights.seed(day(-1) to 79.7)
            val vm = vm(day(0))

            assertFalse(vm.state.value.isEdit)
            vm.onEvent(WeighInEvent.Delete)

            assertEquals(1, weights.entries.value.size)
        }

    @Test
    fun unrelatedEntriesAreNotTouchedWhenOneDayIsReplaced() =
        runTest {
            weights.seed(day(-2) to 79.0, day(-1) to 79.5)
            val vm = vm()
            vm.type("80")

            vm.effects.test {
                vm.onEvent(WeighInEvent.Save)
                awaitItem()
            }

            assertEquals(
                listOf(WeightEntry(day(-2), 79.0, 1L, 1L), WeightEntry(day(-1), 79.5, 1L, 1L)),
                weights.entries.value.take(2),
            )
        }
}

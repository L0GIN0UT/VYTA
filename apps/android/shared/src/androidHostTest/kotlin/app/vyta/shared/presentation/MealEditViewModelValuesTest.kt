package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.ComputeWeekAverage
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDiaryDay
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.RemoveDiaryEntry
import app.vyta.shared.diary.RestoreDiaryEntry
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.UnitInput
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.diary.DiaryHandoff
import app.vyta.shared.presentation.diary.MealEditActions
import app.vyta.shared.presentation.diary.MealEditEffect
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.MealEditUiState
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.shared.presentation.diary.PORTION_SETTLE_MILLIS
import app.vyta.shared.presentation.diary.UndoMealEdit
import app.vyta.shared.presentation.diary.hasInvalidValue
import app.vyta.shared.settings.InMemorySettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MealEditViewModelValuesTest : MealEditViewModelTestBase() {
    @Test
    fun aTypedValueOutsideTheRangeIsKeptAsTypedAndNeverSaved() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 5200.0))
            advanceTimeBy(PORTION_SETTLE_MILLIS * 2)

            val row = latest().items.single()
            assertEquals(5200.0, row.invalidValue)
            assertEquals(250.0, row.item.quantity.grams, MEAL_EDIT_EPS, "the last valid portion stays")
            assertEquals(250.0, env.diary.get(entry.id)?.grams)
            assertTrue(latest().hasInvalidValue)
        }

    @Test
    fun aValidValueOrAStepClearsTheInvalidOne() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 5200.0))
            vm.onEvent(MealEditEvent.SetValue(entry.id, 300.0))
            assertNull(latest().items.single().invalidValue)
            assertEquals(
                300.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                MEAL_EDIT_EPS,
            )

            vm.onEvent(MealEditEvent.SetValue(entry.id, 0.0))
            assertEquals(0.0, latest().items.single().invalidValue)
            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            assertNull(latest().items.single().invalidValue)
            assertEquals(
                310.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                MEAL_EDIT_EPS,
            )
        }

    @Test
    fun doneWaitsWhileATypedValueStillNeedsFixingThenCloses() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            active(vm)

            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.SetValue(entry.id, 5200.0))
                vm.onEvent(MealEditEvent.Done)
                expectNoEvents()

                vm.onEvent(MealEditEvent.SetValue(entry.id, 300.0))
                vm.onEvent(MealEditEvent.Done)
                awaitItem()
                assertEquals(300.0, env.diary.get(entry.id)?.grams)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun otherValidRowsAreSavedWhileOneRowIsInvalid() =
        runTest {
            val first = oats(250.0)
            val second = add(food("Кефир", Nutrients(50.0, 3.0, 2.0, 4.0)).id, 200.0)
            val vm = viewModel()
            active(vm)

            vm.onEvent(MealEditEvent.SetValue(first.id, 9999.0))
            vm.onEvent(MealEditEvent.Step(second.id, up = true))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            assertEquals(210.0, env.diary.get(second.id)?.grams)
            assertEquals(250.0, env.diary.get(first.id)?.grams)
        }

    @Test
    fun deletingARowWithAnInvalidValueLeavesNoInvalidState() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 5200.0))
            vm.onEvent(MealEditEvent.Delete(entry.id))

            assertTrue(latest().items.isEmpty())
            assertTrue(!latest().hasInvalidValue)
        }

    @Test
    fun theRemainderOfTheDayFollowsTheShownPortionBeforeItIsSaved() =
        runTest {
            env.savePlan(
                PlanInput(Sex.FEMALE, 30, 168.0, 62.0, ActivityLevel.LIGHT, rateKgPerWeek = 0.0),
            )
            val goal = assertNotNull(env.profiles.observePlanFor(DAY).first()).kcalTarget
            val entry = oats(250.0)
            add(food("Гречка", Nutrients(100.0, 3.0, 1.0, 20.0)).id, 100.0, slot = MealSlotKeys.LUNCH)
            val vm = viewModel()
            val latest = active(vm)
            assertEquals(goal - 250 - 100, latest().remainingKcal)
            assertEquals(350, latest().dayKcal)

            vm.onEvent(MealEditEvent.Step(entry.id, up = true))

            assertEquals(goal - 260 - 100, latest().remainingKcal, "live, before anything is saved")
            assertEquals(250.0, env.diary.get(entry.id)?.grams)
        }

    @Test
    fun withoutAPlanThereIsNoRemainder() =
        runTest {
            oats()
            val latest = active(viewModel())

            assertNull(latest().remainingKcal)
            assertEquals(250, latest().dayKcal)
        }

    @Test
    fun moveTargetsSayWhatTheyHoldSoTheSheetCanNameEmptyOnes() =
        runTest {
            oats()
            add(food("Гречка", Nutrients(100.0, 3.0, 1.0, 20.0)).id, 486.0, slot = MealSlotKeys.LUNCH)
            val latest = active(viewModel())

            val lunch = latest().moveTargets.first { it.key == MealSlotKeys.LUNCH }
            val dinner = latest().moveTargets.first { it.key == MealSlotKeys.DINNER }
            assertEquals(486, lunch.kcal)
            assertTrue(!lunch.isEmpty)
            assertTrue(dinner.isEmpty)
        }

    @Test
    fun theStateKnowsTodayToNameTheDay() =
        runTest {
            oats()
            val latest = active(viewModel())

            assertEquals(DAY, latest().today)
            assertEquals(DAY, latest().date)
        }
}

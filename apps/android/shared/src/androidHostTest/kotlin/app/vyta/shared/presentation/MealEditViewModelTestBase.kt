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

internal const val MEAL_EDIT_EPS = 1e-9

@OptIn(ExperimentalCoroutinesApi::class)
abstract class MealEditViewModelTestBase : DbTest() {
    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    protected val settingsStore = InMemorySettingsStore()
    protected val handoff = DiaryHandoff()

    protected fun TestScope.viewModel(appScope: CoroutineScope = backgroundScope, date: LocalDate = DAY) =
        MealEditViewModel(
            date = date,
            slotKey = MealSlotKeys.BREAKFAST,
            observeDay =
                ObserveDiaryDay(
                    env.diary,
                    env.slots,
                    env.foods,
                    env.recipes,
                    ObservePlanFor(env.profiles),
                    ComputeWeekAverage(env.diary),
                    env.clock,
                ),
            actions =
                MealEditActions(
                    update = env.updateEntry,
                    remove = RemoveDiaryEntry(env.diary),
                    undoMeal =
                        UndoMealEdit(
                            RestoreDiaryEntry(env.diary, env.ids, env.clock),
                            env.updateEntry,
                        ),
                ),
            clock = env.clock,
            appScope = appScope,
            settings = settingsStore,
            handoff = handoff,
        )

    protected fun TestScope.active(vm: MealEditViewModel): () -> MealEditUiState {
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return {
            runCurrent()
            vm.state.value
        }
    }

    protected suspend fun oats(grams: Double = 250.0): DiaryEntry =
        add(food("Овсянка", Nutrients(100.0, 10.0, 2.0, 12.0)).id, grams)
}

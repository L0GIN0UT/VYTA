@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.cash.turbine.test
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.ObserveLastPortions
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.food.UnitInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Search as the place where a meal is chosen and a recent food is logged with one tap (flow v8). */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchLoggingTest : DbTest() {
    @BeforeTest
    fun setMain() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(slotKey: String? = null, add: AddDiaryEntry = env.addEntry): SearchViewModel {
        val vm =
            SearchViewModel(
                SearchArgs(slotKey, DAY),
                env.clock,
                ObserveFoodSearch(env.foods, env.recipes, env.computeRecipePer100),
                ToggleFavorite(env.foods),
                logging =
                    SearchLogging(
                        ObserveLoggableSlots(env.slots),
                        ObserveDay(env.diary),
                        ObserveLastPortions(env.diary, env.foods),
                        add,
                        DeleteDiaryEntry(env.diary),
                    ),
            )
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    @Test
    fun withoutAMealTheNextEmptyOneByTimeIsOffered() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)

            // The test clock stands at 12:00: breakfast is done, lunch is next.
            assertEquals(MealSlotKeys.LUNCH, viewModel().state.value.slotKey)

            add(oats.id, 100.0, DAY, MealSlotKeys.LUNCH)
            // Lunch is filled too: the next one by time is the snack (16:00), not dinner (19:00).
            assertEquals(MealSlotKeys.SNACK, viewModel().state.value.slotKey)
        }

    @Test
    fun anExplicitMealFromTheDiaryIsKeptEvenWhenItIsFilled() =
        runTest {
            add(food().id, 100.0, DAY, MealSlotKeys.BREAKFAST)

            assertEquals(MealSlotKeys.BREAKFAST, viewModel(MealSlotKeys.BREAKFAST).state.value.slotKey)
        }

    @Test
    fun theContextSheetChangesTheMealAndTheDay() =
        runTest {
            val vm = viewModel()

            vm.onEvent(SearchEvent.ContextChanged(slotKey = MealSlotKeys.DINNER, date = YESTERDAY))
            runCurrent()

            assertEquals(MealSlotKeys.DINNER, vm.state.value.slotKey)
            assertEquals(YESTERDAY, vm.state.value.date)
            assertTrue(
                vm.state.value.slots
                    .any { it.key == MealSlotKeys.LUNCH },
                "the sheet lists the meals",
            )
        }

    @Test
    fun recentFoodsCarryTheirLastPortion() =
        runTest {
            val banana = food("Банан", Nutrients(89.0, 1.0, 0.3, 23.0), listOf(UnitInput(name = "шт", grams = 120.0)))
            val unit = env.foods.units(banana.id).single()
            env.addEntry(
                app.vyta.shared.diary.AddEntryRequest(
                    YESTERDAY,
                    MealSlotKeys.SNACK,
                    app.vyta.shared.diary.EntryTarget
                        .OfFood(banana.id),
                    app.vyta.shared.diary.Portion
                        .OfUnit(unit.id, 1.0),
                ),
            )
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 150.0, YESTERDAY)

            val last = viewModel().state.value.lastPortions

            val bananaPortion = last.getValue(banana.id)
            assertEquals(107, bananaPortion.kcal)
            assertIs<ItemQuantity.Household>(bananaPortion.quantity)
            assertEquals(150.0, last.getValue(oats.id).quantity.grams)
            assertEquals(YESTERDAY, last.getValue(oats.id).date)
        }

    @Test
    fun theQuickAddLogsTheLastPortionIntoTheChosenMealAndCanBeTakenBack() =
        runTest {
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 150.0, YESTERDAY)
            val vm = viewModel(MealSlotKeys.DINNER)

            vm.effects.test {
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()

                val logged = assertIs<SearchEffect.Logged>(awaitItem())
                assertEquals(150, logged.kcal)
                assertEquals(MealSlotKeys.DINNER, logged.slotKey)
                assertEquals(false, logged.dayClosed)
                val entry = env.diary.entries(DAY, MealSlotKeys.DINNER).single()
                assertEquals(150.0, entry.grams)

                vm.onEvent(SearchEvent.UndoLogged(logged.entryId))
                runCurrent()
                assertEquals(0, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun quickAddingToAPastDayLogsThereAndToAClosedDayReportsIt() =
        runTest {
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 100.0, DAY)
            env.diary.setCompleted(YESTERDAY, true)
            val vm = viewModel(MealSlotKeys.DINNER)
            vm.onEvent(SearchEvent.ContextChanged(date = YESTERDAY))
            runCurrent()

            vm.effects.test {
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()

                val logged = assertIs<SearchEffect.Logged>(awaitItem())
                assertEquals(YESTERDAY, logged.date)
                assertTrue(logged.dayClosed)
                assertEquals(1, env.diary.entries(YESTERDAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun twoQuickAddTapsOnTheSameFoodLogItOnce() =
        runTest {
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 150.0, YESTERDAY)
            val vm = viewModel(MealSlotKeys.DINNER)

            vm.effects.test {
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()

                assertIs<SearchEffect.Logged>(awaitItem())
                assertEquals(1, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aFoodCanBeQuickAddedAgainOnceTheFirstTapIsDone() =
        runTest {
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 150.0, YESTERDAY)
            val vm = viewModel(MealSlotKeys.DINNER)

            vm.effects.test {
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()
                assertIs<SearchEffect.Logged>(awaitItem())
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()
                assertIs<SearchEffect.Logged>(awaitItem())

                assertEquals(2, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anUndoThatFailsIsReported() =
        runTest {
            val vm = viewModel(MealSlotKeys.DINNER)

            vm.effects.test {
                vm.onEvent(SearchEvent.UndoLogged("no-such-entry"))
                runCurrent()

                assertEquals(SearchEffect.UndoFailed, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A diary whose write is cancelled mid-way (the screen left): the "+" must not stay locked. */
    private class CancellingDiary(
        private val real: DiaryRepository,
    ) : DiaryRepository by real {
        var cancel = true

        override suspend fun insert(entries: List<DiaryEntry>) {
            if (cancel) throw CancellationException("cancelled")
            real.insert(entries)
        }
    }

    @Test
    fun aQuickAddThatDiesMidWayDoesNotLockThePlusForever() =
        runTest {
            val oats = food("Овсянка", Nutrients(100.0, 3.0, 2.0, 15.0))
            add(oats.id, 150.0, YESTERDAY)
            val diary = CancellingDiary(env.diary)
            val failing =
                AddDiaryEntry(diary, env.foods, env.recipes, env.slots, env.computeRecipePer100, env.ids, env.clock)
            val vm = viewModel(MealSlotKeys.DINNER, failing)

            vm.onEvent(SearchEvent.QuickAdd(oats.id))
            runCurrent()
            assertEquals(0, env.diary.entries(DAY, MealSlotKeys.DINNER).size, "the cancelled write stored nothing")

            diary.cancel = false
            vm.effects.test {
                vm.onEvent(SearchEvent.QuickAdd(oats.id))
                runCurrent()

                assertIs<SearchEffect.Logged>(awaitItem())
                assertEquals(1, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }
}

package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.ComputeWeekAverage
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DeleteDiaryEntry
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
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.diary.DiaryHandoff
import app.vyta.shared.presentation.diary.MealEditActions
import app.vyta.shared.presentation.diary.MealEditEffect
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.MealEditUiState
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.shared.presentation.diary.PORTION_SETTLE_MILLIS
import app.vyta.shared.presentation.diary.UndoMealEdit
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EPS = 1e-9
private val TOMORROW = LocalDate(2026, 3, 11)

@OptIn(ExperimentalCoroutinesApi::class)
class MealEditViewModelTest : DbTest() {
    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private val settingsStore = InMemorySettingsStore()
    private val handoff = DiaryHandoff()

    private fun TestScope.viewModel(appScope: CoroutineScope = backgroundScope, date: LocalDate = DAY) =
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
                    copy = env.copy,
                    undoMeal =
                        UndoMealEdit(
                            RestoreDiaryEntry(env.diary, env.ids, env.clock),
                            DeleteDiaryEntry(env.diary),
                            env.updateEntry,
                        ),
                ),
            clock = env.clock,
            appScope = appScope,
            settings = settingsStore,
            handoff = handoff,
        )

    private fun TestScope.active(vm: MealEditViewModel): () -> MealEditUiState {
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return {
            runCurrent()
            vm.state.value
        }
    }

    private suspend fun oats(grams: Double = 250.0): DiaryEntry =
        add(food("Овсянка", Nutrients(100.0, 10.0, 2.0, 12.0)).id, grams)

    @Test
    fun showsTheItemsOfTheMealWithTheirSums() =
        runTest {
            oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            assertTrue(latest().loaded)
            assertEquals(
                "Овсянка",
                latest()
                    .items
                    .single()
                    .item.name,
            )
            assertEquals(250, latest().sums.kcalRounded)
            assertEquals(25, latest().sums.proteinRounded)
        }

    @Test
    fun aStepUpdatesTheHeaderAtOnceAndIsWrittenOnlyAfterTheSettleTime() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            vm.onEvent(MealEditEvent.Step(entry.id, up = true))

            assertEquals(270, latest().sums.kcalRounded, "live, before anything is saved")
            assertEquals(
                270.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                EPS,
            )
            assertEquals(250.0, env.diary.get(entry.id)?.grams, "not written yet")

            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            assertEquals(270.0, env.diary.get(entry.id)?.grams)
            assertEquals(2, outboxOf("diary_entry").size, "one insert and ONE update for two taps")
        }

    @Test
    fun aRunOfTapsKeepsRestartingTheSettleTimer() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            active(vm)

            repeat(5) {
                vm.onEvent(MealEditEvent.Step(entry.id, up = false))
                advanceTimeBy(PORTION_SETTLE_MILLIS - 100)
            }
            assertEquals(250.0, env.diary.get(entry.id)?.grams)

            advanceTimeBy(PORTION_SETTLE_MILLIS)
            assertEquals(200.0, env.diary.get(entry.id)?.grams)
        }

    @Test
    fun aTypedValueIsClampedIntoTheAllowedRange() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 99_999.0))

            assertEquals(
                5000.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                EPS,
            )
            assertTrue(!latest().items.single().canIncrement)
        }

    @Test
    fun householdUnitsStepByOneUnit() =
        runTest {
            val banana = food("Банан", Nutrients(100.0, 1.0, 0.0, 22.0), listOf(UnitInput(name = "шт", grams = 120.0)))
            val unit = env.foods.units(banana.id).single()
            val entry =
                env
                    .addEntry(
                        AddEntryRequest(
                            DAY,
                            MealSlotKeys.BREAKFAST,
                            EntryTarget.OfFood(banana.id),
                            Portion.OfUnit(unit.id, 1.0),
                        ),
                    ).successOrFail()
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            assertEquals(240.0, env.diary.get(entry.id)?.grams)
            assertEquals(unit.id, env.diary.get(entry.id)?.unitId)
            assertEquals(240, latest().sums.kcalRounded)
        }

    @Test
    fun doneSavesWhatIsPendingThenClosesTheScreen() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            active(vm)

            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.Step(entry.id, up = true))
                vm.onEvent(MealEditEvent.Done)

                awaitItem()
                assertEquals(260.0, env.diary.get(entry.id)?.grams)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun leavingTheScreenHandsPendingEditsToTheAppScope() =
        runTest {
            val entry = oats(250.0)
            val appJob = Job()
            val appScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + appJob)
            val owner = androidx.lifecycle.ViewModelStore()
            val vm = viewModel(appScope)
            active(vm)
            owner.put("vm", vm)

            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            owner.clear()

            assertEquals(260.0, env.diary.get(entry.id)?.grams)
            appJob.cancel()
        }

    @Test
    fun deletingOffersUndoAndUndoBringsItBackAsANewEntry() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Delete(entry.id))

                val effect = assertIs<MealEditEffect.Undoable>(awaitItem())
                val deleted = assertIs<MealUndo.Deleted>(effect.undo)
                assertEquals("Овсянка", deleted.name)
                assertTrue(latest().items.isEmpty())
                assertEquals(0, latest().sums.kcalRounded)

                vm.onEvent(MealEditEvent.Undo(deleted))

                val item = latest().items.single().item
                assertNotEquals(entry.id, item.entryId)
                assertEquals(250.0, item.quantity.grams, EPS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun movingAnItemChangesItsSlotAndNeverOffersTheCurrentOne() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            val latest = active(vm)
            assertTrue(latest().moveTargets.none { it.key == MealSlotKeys.BREAKFAST })
            assertNull(latest().movingEntryId)

            vm.onEvent(MealEditEvent.OpenMove(entry.id))
            assertEquals(entry.id, latest().movingEntryId)
            vm.onEvent(MealEditEvent.MoveTo(MealSlotKeys.DINNER))

            assertEquals(MealSlotKeys.DINNER, env.diary.get(entry.id)?.mealSlot)
            assertTrue(latest().items.isEmpty())
            assertNull(latest().movingEntryId)
        }

    @Test
    fun copyingToTomorrowCopiesTheMealAndUndoRemovesTheCopies() =
        runTest {
            oats()
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.CopyToTomorrow)

                val effect = assertIs<MealEditEffect.Undoable>(awaitItem())
                val copied = assertIs<MealUndo.Copied>(effect.undo)
                assertEquals(1, env.diary.entries(TOMORROW, MealSlotKeys.BREAKFAST).size)

                vm.onEvent(MealEditEvent.Undo(copied))
                assertEquals(0, env.diary.entries(TOMORROW).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun twoTapsOnCopyCopyTheMealOnceAndTheActionIsOfferedNoMore() =
        runTest {
            oats()
            val vm = viewModel()
            val latest = active(vm)
            assertTrue(latest().canCopyToTomorrow)

            vm.effects.test {
                vm.onEvent(MealEditEvent.CopyToTomorrow)
                vm.onEvent(MealEditEvent.CopyToTomorrow)

                val copied = assertIs<MealUndo.Copied>(assertIs<MealEditEffect.Undoable>(awaitItem()).undo)
                expectNoEvents()
                assertEquals(TOMORROW, copied.target)
                assertEquals(1, env.diary.entries(TOMORROW, MealSlotKeys.BREAKFAST).size)
                assertTrue(!latest().canCopyToTomorrow)

                vm.onEvent(MealEditEvent.Undo(copied))
                assertTrue(latest().canCopyToTomorrow, "undone: offered again")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun copyToTomorrowIsNotOfferedOnTomorrowItself() =
        runTest {
            add(food().id, 100.0, TOMORROW)
            val latest = active(viewModel(date = TOMORROW))

            assertTrue(latest().items.isNotEmpty())
            assertTrue(!latest().canCopyToTomorrow)
        }

    @Test
    fun anExternalUpdateAfterTheSettleTimeSurvivesDone() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)
            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)
            assertEquals(260.0, env.diary.get(entry.id)?.grams)

            // Another device changes the row after our write.
            env.diary.update(env.diary.get(entry.id)!!.copy(grams = 300.0, updatedAt = env.clock.millis + 1))
            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.Done)
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(300.0, env.diary.get(entry.id)?.grams, "Done must not write the stale 260 again")
            assertEquals(
                300.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
            )
        }

    @Test
    fun doneWritesEachChangedRowOnce() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            active(vm)
            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.Done)
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(2, outboxOf("diary_entry").size, "one insert and one update, nothing rewritten by Done")
        }

    @Test
    fun doneTwiceClosesOnce() =
        runTest {
            oats()
            val vm = viewModel()
            active(vm)

            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.Done)
                vm.onEvent(MealEditEvent.Done)

                awaitItem()
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aFailedWriteDropsThePendingPortionAndReportsIt() =
        runTest {
            val per100 = Nutrients(100.0, 1.0, 0.0, 22.0)
            val banana = food("Банан", per100, listOf(UnitInput(name = "шт", grams = 120.0)))
            val unit = env.foods.units(banana.id).single()
            val entry =
                env
                    .addEntry(
                        AddEntryRequest(
                            DAY,
                            MealSlotKeys.BREAKFAST,
                            EntryTarget.OfFood(banana.id),
                            Portion.OfUnit(unit.id, 1.0),
                        ),
                    ).successOrFail()
            val vm = viewModel()
            val latest = active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Step(entry.id, up = true))
                // The household unit is removed from the food before the write: the write cannot be done.
                env.saveFood(ManualFoodInput(id = banana.id, name = "Банан", per100 = per100, units = emptyList()))
                advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

                assertEquals(MealEditEffect.ActionFailed, awaitItem())
                assertEquals(
                    120.0,
                    latest()
                        .items
                        .single()
                        .item.quantity.grams,
                    EPS,
                    "shows what is stored",
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun deletingWithinTheSettleTimeOfAStepDoesNotBringTheRowBack() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Step(entry.id, up = true))
                vm.onEvent(MealEditEvent.Delete(entry.id))
                assertIs<MealEditEffect.Undoable>(awaitItem())
                advanceTimeBy(PORTION_SETTLE_MILLIS * 2)

                expectNoEvents()
                assertTrue(latest().items.isEmpty())
                assertEquals(0, env.diary.entries(DAY).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun twoTapsOnDeleteRemoveTheRowOnceWithOneUndoAndNoFailure() =
        runTest {
            val entry = oats()
            // A queued dispatcher: both taps arrive before the first delete has run, as with a real double tap.
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Delete(entry.id))
                vm.onEvent(MealEditEvent.Delete(entry.id))
                runCurrent()

                assertIs<MealEditEffect.Undoable>(awaitItem())
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun copyGoesToTheDayAfterTheNewTodayWhenTheEditorStayedOpenOverMidnight() =
        runTest {
            oats()
            val vm = viewModel()
            active(vm)
            env.clock.millis += 13 * 3_600_000L // 01:00 on the 11th: today is now the 11th

            vm.effects.test {
                vm.onEvent(MealEditEvent.CopyToTomorrow)

                val copied = assertIs<MealUndo.Copied>(assertIs<MealEditEffect.Undoable>(awaitItem()).undo)
                assertEquals(LocalDate(2026, 3, 12), copied.target)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aWrittenPortionIsForgottenOnceTheStoreHasMovedOn() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)
            vm.onEvent(MealEditEvent.Step(entry.id, up = true))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            env.diary.update(env.diary.get(entry.id)!!.copy(grams = 300.0, updatedAt = env.clock.millis + 1))

            assertEquals(
                300.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                EPS,
            )
            vm.closeRequests.test {
                vm.onEvent(MealEditEvent.Done)
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals(300.0, env.diary.get(entry.id)?.grams)
        }

    @Test
    fun aPortionBasedOnAValueThatChangedMeanwhileIsDroppedInsteadOfWritten() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)
            vm.onEvent(MealEditEvent.Step(entry.id, up = true)) // 260, based on 250

            env.diary.update(env.diary.get(entry.id)!!.copy(grams = 300.0, updatedAt = env.clock.millis + 1))
            advanceTimeBy(PORTION_SETTLE_MILLIS + 1)

            assertEquals(300.0, env.diary.get(entry.id)?.grams, "the other device's value is not overwritten")
            assertEquals(
                300.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                EPS,
            )
        }

    @Test
    fun deletingWritesTheUnsavedPortionFirstSoUndoRestoresWhatWasOnScreen() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            val latest = active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Step(entry.id, up = true))
                vm.onEvent(MealEditEvent.Delete(entry.id))
                val deleted = assertIs<MealUndo.Deleted>(assertIs<MealEditEffect.Undoable>(awaitItem()).undo)
                assertEquals(260.0, deleted.entry.grams)

                vm.onEvent(MealEditEvent.Undo(deleted))

                assertEquals(
                    260.0,
                    latest()
                        .items
                        .single()
                        .item.quantity.grams,
                    EPS,
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aSecondTapOnUndoDoesNotRestoreTheRowTwice() =
        runTest {
            val entry = oats(250.0)
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Delete(entry.id))
                val undo = assertIs<MealEditEffect.Undoable>(awaitItem()).undo

                vm.onEvent(MealEditEvent.Undo(undo))
                vm.onEvent(MealEditEvent.Undo(undo))

                assertEquals(1, env.diary.entries(DAY, MealSlotKeys.BREAKFAST).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anUndoStillOnOfferWhenTheEditorClosesGoesToTheDiary() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.Delete(entry.id))
                val undo = assertIs<MealEditEffect.Undoable>(awaitItem()).undo
                handoff.undos.test {
                    vm.onEvent(MealEditEvent.Done)

                    assertEquals(undo, awaitItem().undo)
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anUndoThatAlreadyRanOutIsNotHandedOver() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            active(vm)
            vm.effects.test {
                vm.onEvent(MealEditEvent.Delete(entry.id))
                awaitItem()
                env.clock.millis += DiaryHandoff.UNDO_WINDOW_MILLIS + 1
                handoff.undos.test {
                    vm.onEvent(MealEditEvent.Done)
                    expectNoEvents()
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun movingOffersAnUndoThatPutsTheItemBack() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            val latest = active(vm)

            vm.effects.test {
                vm.onEvent(MealEditEvent.OpenMove(entry.id))
                vm.onEvent(MealEditEvent.MoveTo(MealSlotKeys.DINNER))
                val moved = assertIs<MealUndo.Moved>(assertIs<MealEditEffect.Undoable>(awaitItem()).undo)
                assertEquals(MealSlotKeys.BREAKFAST, moved.fromSlot)

                vm.onEvent(MealEditEvent.Undo(moved))

                assertEquals(MealSlotKeys.BREAKFAST, env.diary.get(entry.id)?.mealSlot)
                assertEquals(1, latest().items.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aTypedValueOutsideTheRangeIsClampedAndFlagged() =
        runTest {
            val entry = oats()
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 99_999.0))
            assertEquals(entry.id, latest().rangeHintEntryId)

            vm.onEvent(MealEditEvent.SetValue(entry.id, 300.0))
            assertNull(latest().rangeHintEntryId)
        }

    @Test
    fun theLastStepGoesToTheMinimumInsteadOfBeingDisabledEarly() =
        runTest {
            val entry = oats(5.0)
            val vm = viewModel()
            val latest = active(vm)
            assertTrue(latest().items.single().canDecrement)

            vm.onEvent(MealEditEvent.Step(entry.id, up = false))

            assertEquals(
                1.0,
                latest()
                    .items
                    .single()
                    .item.quantity.grams,
                EPS,
            )
            assertTrue(!latest().items.single().canDecrement)
        }

    @Test
    fun theDetailsSettingReachesTheEditorState() =
        runTest {
            oats()
            val latest = active(viewModel())
            assertTrue(!latest().showDetails)

            settingsStore.setAlwaysShowDetailedNutrients(true)

            assertTrue(latest().showDetails)
        }

    @Test
    fun anUnknownMealShowsAsEmptyInsteadOfFailing() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)

            assertTrue(latest().loaded)
            assertTrue(latest().items.isEmpty())
            assertEquals("Завтрак", latest().slotName)
            assertEquals(vm.state.first().date, DAY)
        }
}

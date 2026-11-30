package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.diary.AddWater
import app.vyta.shared.diary.ComputeWeekAverage
import app.vyta.shared.diary.CopyDiaryEntries
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDiaryDay
import app.vyta.shared.diary.RemoveDiaryEntry
import app.vyta.shared.diary.RemoveWater
import app.vyta.shared.diary.RestoreDiaryEntry
import app.vyta.shared.diary.SetDayCompleted
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.diary.DiaryActions
import app.vyta.shared.presentation.diary.DiaryEffect
import app.vyta.shared.presentation.diary.DiaryEvent
import app.vyta.shared.presentation.diary.DiaryFailure
import app.vyta.shared.presentation.diary.DiaryHandoff
import app.vyta.shared.presentation.diary.DiarySync
import app.vyta.shared.presentation.diary.DiarySyncBanner
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.shared.presentation.diary.DiaryUndo
import app.vyta.shared.presentation.diary.DiaryViewModel
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.shared.presentation.diary.UNSENT_BANNER_DELAY_MILLIS
import app.vyta.shared.presentation.diary.UndoMealEdit
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.shared.sync.ObserveSyncStatus
import app.vyta.shared.sync.RequeueDeadOps
import app.vyta.shared.sync.RetryUnsynced
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.test.assertTrue

private const val SECOND_MILLIS = 1_000L
private const val ADDED_WATER_ML = 250

@OptIn(ExperimentalCoroutinesApi::class)
class DiaryViewModelTest : DbTest() {
    private val online = MutableStateFlow(true)
    private val network =
        object : NetworkMonitor {
            override val isOnline = online
        }
    private var syncRequests = 0
    private val scheduler =
        object : SyncScheduler {
            override fun requestSync() {
                syncRequests++
            }

            override fun requestSyncAfter(delaySeconds: Long) = Unit

            override fun schedulePeriodic() = Unit

            override fun cancelAll() = Unit
        }
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )
    private var sentNow = 0
    private val settingsStore = InMemorySettingsStore()
    private val handoff = DiaryHandoff()

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun viewModel() =
        DiaryViewModel(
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
                DiaryActions(
                    AddWater(env.diary),
                    RemoveWater(env.diary),
                    env.copy,
                    DeleteDiaryEntry(env.diary),
                    UndoMealEdit(
                        RestoreDiaryEntry(env.diary, env.ids, env.clock),
                        DeleteDiaryEntry(env.diary),
                        env.updateEntry,
                    ),
                    SetDayCompleted(env.diary),
                ),
            sync =
                DiarySync(
                    status = ObserveSyncStatus(env.database, network, Dispatchers.Unconfined),
                    retry = RetryUnsynced(RequeueDeadOps(env.database, Dispatchers.Unconfined), scheduler),
                    sendNow = { sentNow++ },
                ),
            messages = messages,
            clock = env.clock,
            settings = settingsStore,
            handoff = handoff,
        )

    /** Keeps the state flow active (it only runs while observed) and returns the latest loaded state. */
    private fun TestScope.active(vm: DiaryViewModel): () -> DiaryUiState {
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return {
            runCurrent()
            vm.state.value
        }
    }

    private suspend fun DiaryViewModel.loaded(): DiaryUiState = state.first { it.day != null }

    @Test
    fun opensOnTodayWithItsDay() =
        runTest {
            val vm = viewModel()

            val state = vm.loaded()

            assertEquals(DAY, state.date)
            assertEquals(DAY, state.day?.date)
            assertEquals(0, state.daysFromToday)
        }

    @Test
    fun navigatesBetweenDaysAndNeverFurtherThanTomorrow() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)

            vm.onEvent(DiaryEvent.PreviousDay)
            assertEquals(YESTERDAY, latest().date)
            assertEquals(YESTERDAY, latest().day?.date)

            vm.onEvent(DiaryEvent.NextDay)
            vm.onEvent(DiaryEvent.NextDay)
            vm.onEvent(DiaryEvent.NextDay)
            assertEquals(LocalDate(2026, 3, 11), latest().date)
            assertTrue(!latest().canGoForward)

            vm.onEvent(DiaryEvent.PickDate(LocalDate(2026, 1, 5)))
            assertEquals(LocalDate(2026, 1, 5), latest().date)

            vm.onEvent(DiaryEvent.GoToToday)
            assertEquals(DAY, latest().date)
        }

    @Test
    fun followsTodayAcrossMidnightButNotAPastDayTheUserPicked() =
        runTest {
            env.clock.millis += 11 * 3_600_000L + 59 * 60_000L + 50 * SECOND_MILLIS // 23:59:50 on DAY
            val following = viewModel()
            val followingLatest = active(following)
            val browsing = viewModel()
            val browsingLatest = active(browsing)
            browsing.onEvent(DiaryEvent.PreviousDay)
            assertEquals(DAY, followingLatest().date)

            env.clock.millis += 20 * SECOND_MILLIS
            advanceTimeBy(20 * SECOND_MILLIS)

            assertEquals(LocalDate(2026, 3, 11), followingLatest().date)
            assertEquals(LocalDate(2026, 3, 11), followingLatest().today)
            assertEquals(YESTERDAY, browsingLatest().date, "an explicitly chosen day stays")
            assertEquals(LocalDate(2026, 3, 11), browsingLatest().today)
        }

    @Test
    fun goingBackToTodayFollowsMidnightAgain() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)
            vm.onEvent(DiaryEvent.PreviousDay)
            vm.onEvent(DiaryEvent.NextDay)

            env.clock.millis += 13 * 3_600_000L
            advanceTimeBy(13 * 3_600_000L)

            assertEquals(LocalDate(2026, 3, 11), latest().date)
        }

    @Test
    fun addingWaterWritesAGlassAndOffersUndo() =
        runTest {
            val vm = viewModel()
            vm.loaded()

            vm.effects.test {
                vm.onEvent(DiaryEvent.AddWater)

                val effect = assertIs<DiaryEffect.Undoable>(awaitItem())
                assertEquals(ADDED_WATER_ML, assertIs<DiaryUndo.Water>(effect.undo).ml)
                assertEquals(ADDED_WATER_ML, vm.loaded().day?.waterMl)

                vm.onEvent(DiaryEvent.Undo(effect.undo))
                assertEquals(
                    0,
                    vm.state
                        .first { it.day?.waterMl == 0 }
                        .day
                        ?.waterMl,
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun repeatingYesterdaysMealCopiesItAndUndoRemovesTheCopies() =
        runTest {
            add(food().id, 200.0, YESTERDAY, MealSlotKeys.DINNER)
            val vm = viewModel()
            vm.loaded()

            vm.effects.test {
                vm.onEvent(DiaryEvent.RepeatYesterday(MealSlotKeys.DINNER))

                val effect = assertIs<DiaryEffect.Undoable>(awaitItem())
                val repeated = assertIs<DiaryUndo.Repeated>(effect.undo)
                assertEquals(1, repeated.entryIds.size)
                assertEquals(1, env.diary.entries(DAY, MealSlotKeys.DINNER).size)

                vm.onEvent(DiaryEvent.Undo(repeated))
                assertEquals(0, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                assertEquals(1, env.diary.entries(YESTERDAY, MealSlotKeys.DINNER).size, "yesterday is untouched")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun closingAndReopeningADayFlipsItsCompletedFlag() =
        runTest {
            add(food().id, 200.0, DAY, MealSlotKeys.DINNER)
            val vm = viewModel()
            val latest = active(vm)
            assertTrue(latest().day?.completed == false)

            vm.onEvent(DiaryEvent.CloseDay)
            assertTrue(latest().day?.completed == true)
            assertEquals(1, outboxOf("diary_day").size, "closing is synced like any other change")

            vm.onEvent(DiaryEvent.ReopenDay)
            assertTrue(latest().day?.completed == false)
        }

    @Test
    fun addingToAClosedDayKeepsItClosed() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)
            vm.onEvent(DiaryEvent.CloseDay)

            add(food().id, 100.0, DAY, MealSlotKeys.SNACK)

            assertTrue(latest().day?.completed == true)
            assertTrue(latest().day?.hasConfirmedEntries == true)
        }

    @Test
    fun copyingTheDayPutsEveryMealIntoItsOwnSlotOfTheTargetAndCanBeUndone() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 150.0, DAY, MealSlotKeys.DINNER)
            val target = LocalDate(2026, 3, 11)
            val vm = viewModel()
            vm.loaded()

            vm.effects.test {
                vm.onEvent(DiaryEvent.CopyDay(target))

                val effect = assertIs<DiaryEffect.Undoable>(awaitItem())
                val copied = assertIs<DiaryUndo.DayCopied>(effect.undo)
                assertEquals(target, copied.date)
                assertEquals(2, copied.entryIds.size)
                assertEquals(1, env.diary.entries(target, MealSlotKeys.BREAKFAST).size)
                assertEquals(1, env.diary.entries(target, MealSlotKeys.DINNER).size)

                vm.onEvent(DiaryEvent.Undo(copied))
                assertEquals(0, env.diary.entries(target).size)
                assertEquals(2, env.diary.entries(DAY).size, "the source day is untouched")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun copyingADayWithNothingLoggedSaysThereIsNothingToCopy() =
        runTest {
            val vm = viewModel()
            vm.loaded()

            vm.effects.test {
                vm.onEvent(DiaryEvent.CopyDay(LocalDate(2026, 3, 11)))

                assertEquals(DiaryEffect.NothingToRepeat, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun repeatingAnEmptyMealSaysThereIsNothingToRepeat() =
        runTest {
            val vm = viewModel()
            vm.loaded()

            vm.effects.test {
                vm.onEvent(DiaryEvent.RepeatYesterday(MealSlotKeys.LUNCH))

                assertEquals(DiaryEffect.NothingToRepeat, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun theSyncStripFollowsNetworkAndOutboxState() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)
            assertEquals(DiarySyncBanner.None, latest().banner)

            env.diary.addWater(DAY, 100)
            env.diary.addWater(DAY, 100)
            assertEquals(DiarySyncBanner.None, latest().banner, "a fresh edit is not worth a strip yet")
            advanceTimeBy(UNSENT_BANNER_DELAY_MILLIS + 1)
            assertEquals(DiarySyncBanner.Unsent(2), latest().banner)

            online.value = false
            assertEquals(DiarySyncBanner.Offline, latest().banner)

            env.database.outboxQueries.markDead(env.outbox().first().op_id)
            assertEquals(DiarySyncBanner.Failed(1), latest().banner, "refused changes win over offline")
        }

    @Test
    fun theDayIsShownAtOnceEvenWhenUnsentChangesAreStillWaitingForTheirStrip() =
        runTest {
            env.diary.addWater(DAY, 100) // an op is pending before the screen opens

            val state = viewModel().loaded()

            assertEquals(DAY, state.day?.date)
            assertEquals(DiarySyncBanner.None, state.banner)
        }

    @Test
    fun theUnsentStripNeverFlickersForAnEditThatIsSentQuickly() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)

            env.diary.addWater(DAY, 100)
            advanceTimeBy(UNSENT_BANNER_DELAY_MILLIS - 1_000)
            env.database.outboxQueries.deleteByOpId(env.outbox().first().op_id) // the sync run took it
            advanceTimeBy(UNSENT_BANNER_DELAY_MILLIS)

            assertEquals(DiarySyncBanner.None, latest().banner)
        }

    @Test
    fun twoTapsOnRepeatCopyTheMealOnceAndOfferOneUndo() =
        runTest {
            add(food().id, 200.0, YESTERDAY, MealSlotKeys.DINNER)
            // A queued dispatcher: both taps arrive before the first copy has run, as with a real double tap.
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(DiaryEvent.RepeatYesterday(MealSlotKeys.DINNER))
                vm.onEvent(DiaryEvent.RepeatYesterday(MealSlotKeys.DINNER))
                runCurrent()

                assertIs<DiaryEffect.Undoable>(awaitItem())
                expectNoEvents()
                assertEquals(1, env.diary.entries(DAY, MealSlotKeys.DINNER).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun undoRemovesTheExactGlassAndNotTheLatestOne() =
        runTest {
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(DiaryEvent.AddWater)
                val first = assertIs<DiaryUndo.Water>(assertIs<DiaryEffect.Undoable>(awaitItem()).undo)
                env.clock.millis += 1_000
                vm.onEvent(DiaryEvent.AddWater)
                val second = assertIs<DiaryUndo.Water>(assertIs<DiaryEffect.Undoable>(awaitItem()).undo)

                vm.onEvent(DiaryEvent.Undo(first))

                assertEquals(
                    listOf(second.entryId),
                    env.diary
                        .observeDay(DAY)
                        .first()
                        .water
                        .map { it.id },
                )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anUndoHandedOverByTheEditorReachesTheDiaryAndWorks() =
        runTest {
            val entry = add(food().id, 100.0)
            val removed = RemoveDiaryEntry(env.diary)(entry.id).successOrFail()
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                handoff.post(MealUndo.Deleted(removed, "Овсянка"), offeredAtMillis = env.clock.millis)

                val effect = assertIs<DiaryEffect.Undoable>(awaitItem())
                vm.onEvent(DiaryEvent.Undo(effect.undo))

                assertEquals(1, env.diary.entries(DAY).size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anUndoHandedOverTooLongAgoIsNotOffered() =
        runTest {
            val removed = RemoveDiaryEntry(env.diary)(add(food().id, 100.0).id).successOrFail()
            val vm = viewModel()
            active(vm)
            val offeredAt = env.clock.millis
            env.clock.millis += DiaryHandoff.UNDO_WINDOW_MILLIS + 1

            vm.effects.test {
                handoff.post(MealUndo.Deleted(removed, null), offeredAtMillis = offeredAt)

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aSecondTapOnTheSameUndoDoesNothing() =
        runTest {
            val removed = RemoveDiaryEntry(env.diary)(add(food().id, 100.0).id).successOrFail()
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                handoff.post(MealUndo.Deleted(removed, null), offeredAtMillis = env.clock.millis)
                val undo = assertIs<DiaryEffect.Undoable>(awaitItem()).undo

                vm.onEvent(DiaryEvent.Undo(undo))
                vm.onEvent(DiaryEvent.Undo(undo))

                assertEquals(1, env.diary.entries(DAY).size, "restored once, not twice")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun undoingAGlassThatWasRemovedElsewhereIsNotAFailure() =
        runTest {
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(DiaryEvent.AddWater)
                val undo = assertIs<DiaryEffect.Undoable>(awaitItem()).undo
                val glass = assertIs<DiaryUndo.Water>(undo)
                env.diary.removeWater(glass.entryId) // another device removed it first

                vm.onEvent(DiaryEvent.Undo(undo))

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun theSyncStatusIsKnownOnceTheFirstRealStatusArrived() =
        runTest {
            val vm = viewModel()

            val state = vm.state.first { it.syncKnown }

            assertEquals(true, state.syncKnown)
        }

    @Test
    fun theDetailsSettingReachesTheState() =
        runTest {
            val vm = viewModel()
            val latest = active(vm)
            assertEquals(false, latest().showDetails)

            settingsStore.setAlwaysShowDetailedNutrients(true)

            assertEquals(true, latest().showDetails)
        }

    @Test
    fun aFailedActionSaysWhichOneFailed() =
        runTest {
            val vm = viewModel()
            active(vm)

            vm.effects.test {
                vm.onEvent(DiaryEvent.Undo(DiaryUndo.Water("no-such-glass", ADDED_WATER_ML)))

                assertEquals(DiaryEffect.Failed(DiaryFailure.UNDO), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun sendNowAsksForASyncRun() =
        runTest {
            val vm = viewModel()

            messages.messages.test {
                vm.onEvent(DiaryEvent.SendNow)

                assertEquals(UserMessage.SendStarted, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(1, sentNow)
        }

    @Test
    fun retryingPutsDeadOpsBackSchedulesASyncAndTellsTheUser() =
        runTest {
            env.diary.addWater(DAY, 100)
            env.database.outboxQueries.markDead(env.outbox().single().op_id)
            val vm = viewModel()

            messages.messages.test {
                vm.onEvent(DiaryEvent.RetryFailed)

                assertEquals(UserMessage.SyncRetried, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals(1, syncRequests)
            assertEquals(
                0L,
                env.database.outboxQueries
                    .countDead()
                    .executeAsOne(),
            )
        }
}

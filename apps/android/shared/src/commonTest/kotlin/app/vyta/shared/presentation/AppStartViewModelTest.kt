@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.testUser
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.goals.ObservePlanPresence
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.presentation.app.AppStartViewModel
import app.vyta.shared.presentation.app.RestoringEvent
import app.vyta.shared.presentation.profile.ProfileSync
import app.vyta.shared.presentation.profile.RetryResult
import app.vyta.shared.sync.RecordingLocalDataGuard
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncOutcome
import app.vyta.shared.sync.SyncStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppStartViewModelTest {
    private val profiles = FakeProfileRepository()
    private val messages = UserMessages(SilentLogger)
    private val syncState = InMemorySyncState()
    private val guard = RecordingLocalDataGuard()
    private val sync = CountingSync()

    @BeforeTest
    fun setUp() {
        installTestMain()
        // The usual case: the owner is known and the first pull is done, so "no plan" means a new user.
        runBlocking { guard.onLogin("u") }
        syncState.values.value = mapOf(SyncStateStore.INITIAL_PULL_COMPLETE to "1")
    }

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun viewModel(auth: FakeAuthRepository, localGuard: RecordingLocalDataGuard = guard) =
        AppStartViewModel(auth, ObservePlanPresence(profiles, syncState, localGuard), syncState, sync, messages)

    private fun restoring(
        canContinue: Boolean,
        failed: Boolean = false,
        retrying: Boolean = false,
    ) = AppDestination.RestoringData(canContinue, failed, retrying)

    private fun awaitingPull() {
        syncState.values.value = emptyMap()
    }

    @Test
    fun noPlanBeforeTheInitialPullWaitsInRestoringDataAndTriggersASync() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth).state.test {
                assertEquals(AppDestination.Loading, awaitItem())
                auth.restore()
                assertEquals(restoring(false), awaitItem())
                assertEquals(1, sync.syncs)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aPlanArrivingByThePullOpensMainNeverOnboarding() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(false), awaitItem())

                profiles.plan.value = aPlan()
                syncState.values.value = mapOf(SyncStateStore.INITIAL_PULL_COMPLETE to "1")

                assertEquals(AppDestination.Main, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun anEmptyServerAfterTheCompletedPullMeansOnboarding() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(false), awaitItem())

                syncState.values.value = mapOf(SyncStateStore.INITIAL_PULL_COMPLETE to "1")

                assertEquals(AppDestination.Onboarding, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aFailedSyncOffersToContinueWithoutSyncAndTheChoiceLeadsToOnboarding() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(false), awaitItem())

                syncState.values.value = mapOf(SyncStateStore.LAST_FAILURE to "Network")
                assertEquals(restoring(canContinue = true, failed = true), awaitItem())

                viewModel.onEvent(RestoringEvent.ContinueWithoutSync)
                assertEquals(AppDestination.Onboarding, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aSlowPullOffersToContinueAfterTenSeconds() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(false), awaitItem())

                advanceTimeBy(AppStartViewModel.SLOW_AFTER_MILLIS - 1)
                expectNoEvents()
                advanceTimeBy(2)
                assertEquals(restoring(true), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun retryKeepsTheFailedStateAndRunsASyncAgain() =
        runTest {
            awaitingPull()
            syncState.values.value = mapOf(SyncStateStore.LAST_FAILURE to "Network")
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(canContinue = true, failed = true), awaitItem())
                val before = sync.syncs
                // The engine clears the marker when the run works.
                sync.onSync = { syncState.values.value = emptyMap() }

                viewModel.onEvent(RestoringEvent.Retry)

                assertEquals(before + 1, sync.syncs)
                assertEquals(restoring(canContinue = false, failed = false, retrying = true), awaitItem())
                advanceTimeBy(AppStartViewModel.MIN_RETRY_PROGRESS_MILLIS + 1)
                assertEquals(restoring(canContinue = false, failed = false), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aRetryShowsProgressForAtLeastSixHundredMillisecondsEvenIfItFailsAtOnce() =
        runTest {
            awaitingPull()
            syncState.values.value = mapOf(SyncStateStore.LAST_FAILURE to "Network")
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                assertEquals(restoring(canContinue = true, failed = true), awaitItem())
                // The run fails again at once, the way it does offline.
                sync.onSync = { syncState.values.value = mapOf(SyncStateStore.LAST_FAILURE to "Network") }

                viewModel.onEvent(RestoringEvent.Retry)
                assertEquals(restoring(canContinue = true, failed = true, retrying = true), awaitItem())

                advanceTimeBy(AppStartViewModel.MIN_RETRY_PROGRESS_MILLIS - 1)
                expectNoEvents()
                advanceTimeBy(2)
                assertEquals(restoring(canContinue = true, failed = true), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun tapsOnRetryWhileOneRunsAreIgnored() =
        runTest {
            awaitingPull()
            syncState.values.value = mapOf(SyncStateStore.LAST_FAILURE to "Network")
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                awaitItem()
                val before = sync.syncs

                viewModel.onEvent(RestoringEvent.Retry)
                viewModel.onEvent(RestoringEvent.Retry)
                viewModel.onEvent(RestoringEvent.Retry)
                advanceTimeBy(AppStartViewModel.MIN_RETRY_PROGRESS_MILLIS + 1)

                assertEquals(before + 1, sync.syncs)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun signingOutWithNobodySubscribedThenTheSameUserSigningInWaitsAgainInsteadOfOnboarding() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)
            viewModel.state.test {
                awaitItem()
                auth.restore()
                awaitItem()
                viewModel.onEvent(RestoringEvent.ContinueWithoutSync)
                assertEquals(AppDestination.Onboarding, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            advanceTimeBy(STOP_TIMEOUT_PLUS) // the screen is gone: nothing observes the state any more

            auth.state.value = SessionState.SignedOut
            auth.state.value = SessionState.SignedIn(testUser)

            viewModel.state.test {
                assertEquals(restoring(canContinue = false), expectMostRecentItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun signingOutInsideTheWaitGoesStraightToAuthWithoutAFlashOfTheOldState() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                awaitItem()
                viewModel.onEvent(RestoringEvent.ContinueWithoutSync)
                assertEquals(AppDestination.Onboarding, awaitItem())

                auth.state.value = SessionState.SignedOut

                assertEquals(AppDestination.Auth, awaitItem())
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun continuingWithoutSyncIsForgottenOnSignOut() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                awaitItem()
                viewModel.onEvent(RestoringEvent.ContinueWithoutSync)
                assertEquals(AppDestination.Onboarding, awaitItem())

                auth.state.value = SessionState.SignedOut
                assertEquals(AppDestination.Auth, awaitItem())
                auth.state.value = SessionState.SignedIn(testUser)

                assertEquals(restoring(false), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aClockSetBackNeverSendsAUserWithAPlanToOnboardingOrRestoring() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            // Valid from a date that is still in the future of this device's clock.
            profiles.plan.value = aPlan().copy(validFrom = LocalDate(2999, 1, 1))

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun withoutAnOwnerThereIsNothingToWaitFor() =
        runTest {
            awaitingPull()
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth, RecordingLocalDataGuard()).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Onboarding, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun staysLoadingUntilTheStoredSessionIsRestoredNeverFlashingTheAuthScreen() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            profiles.plan.value = aPlan()

            viewModel(auth).state.test {
                assertEquals(AppDestination.Loading, awaitItem())
                expectNoEvents()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun signedOutAfterRestoreGoesToAuth() =
        runTest {
            val auth = FakeAuthRepository()

            viewModel(auth).state.test {
                assertEquals(AppDestination.Loading, awaitItem())
                auth.restore()
                assertEquals(AppDestination.Auth, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun signedInWithoutAPlanGoesToOnboardingNotThroughMain() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))

            viewModel(auth).state.test {
                assertEquals(AppDestination.Loading, awaitItem())
                auth.restore()
                assertEquals(AppDestination.Onboarding, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun loginMovesFromAuthToOnboardingAndSavingThePlanMovesToMain() =
        runTest {
            val auth = FakeAuthRepository()

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Auth, awaitItem())

                auth.state.value = SessionState.SignedIn(testUser)
                assertEquals(AppDestination.Onboarding, awaitItem())

                profiles.plan.value = aPlan()
                assertEquals(AppDestination.Main, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun losingTheSessionInsideMainReturnsToAuth() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            profiles.plan.value = aPlan()

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())

                auth.state.value = SessionState.SignedOut

                assertEquals(AppDestination.Auth, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun editingTheGoalKeepsTheUserInMain() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            profiles.plan.value = aPlan()

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())

                profiles.plan.value = aPlan().copy(id = "plan-2", kcalTarget = 2400)

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun resubscribingAfterTheStopTimeoutShowsNoLoadingFlash() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            profiles.plan.value = aPlan()
            val viewModel = viewModel(auth)

            viewModel.state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            advanceTimeBy(STOP_TIMEOUT_PLUS)

            viewModel.state.test {
                assertEquals(AppDestination.Main, awaitItem(), "the last destination is replayed, never Loading")
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun pendingMessagesAreDroppedWhenTheSessionEnds() =
        runTest {
            val auth = FakeAuthRepository(storedSession = SessionState.SignedIn(testUser))
            profiles.plan.value = aPlan()

            viewModel(auth).state.test {
                awaitItem()
                auth.restore()
                assertEquals(AppDestination.Main, awaitItem())
                messages.post(UserMessage.EntryDeleted)

                auth.state.value = SessionState.SignedOut
                assertEquals(AppDestination.Auth, awaitItem())

                messages.messages.test {
                    expectNoEvents()
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aFailedRestoreIsTreatedAsSignedOut() =
        runTest {
            val auth = FakeAuthRepository(restoreFailure = IllegalStateException("keystore"))

            viewModel(auth).state.test {
                assertEquals(AppDestination.Loading, awaitItem())
                runCatching { auth.restore() }
                assertEquals(AppDestination.Auth, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
}

private const val STOP_TIMEOUT_PLUS = 6_000L

private object SilentLogger : SyncLogger {
    override fun warn(message: String) = Unit
}

/** In-memory [SyncStateStore]; tests flip [values] to simulate the sync engine's bookkeeping. */
private class InMemorySyncState : SyncStateStore {
    val values = MutableStateFlow<Map<String, String>>(emptyMap())

    override suspend fun get(key: String): String? = values.value[key]

    override suspend fun set(key: String, value: String) {
        values.value += key to value
    }

    override suspend fun remove(key: String) {
        values.value -= key
    }

    override fun observe(key: String): Flow<String?> = values.map { it[key] }
}

private class CountingSync : ProfileSync {
    var syncs = 0

    /** Runs inside every sync, like the engine recording a failure. */
    var onSync: () -> Unit = {}

    override fun status(): Flow<SyncStatus> = MutableStateFlow(SyncStatus(0, 0, 0, null, true))

    override suspend fun syncNow(): SyncOutcome {
        syncs++
        onSync()
        return SyncOutcome.Success(0, 0, 0, false)
    }

    override suspend fun retryFailed(): RetryResult = RetryResult.DONE
}

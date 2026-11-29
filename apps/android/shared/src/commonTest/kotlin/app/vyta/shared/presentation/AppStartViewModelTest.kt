@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.testUser
import app.vyta.shared.goals.ObserveHasPlan
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.presentation.app.AppStartViewModel
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppStartViewModelTest {
    private val profiles = FakeProfileRepository()
    private val messages = UserMessages(SilentLogger)

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun viewModel(auth: FakeAuthRepository) = AppStartViewModel(auth, ObserveHasPlan(profiles), messages)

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

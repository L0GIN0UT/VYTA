package app.vyta.shared.presentation.profile

import app.cash.turbine.test
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.User
import app.vyta.shared.auth.testUser
import app.vyta.shared.common.MutableClock
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.ObserveCurrentPlan
import app.vyta.shared.goals.ObserveProfile
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedGoal
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.aPlan
import app.vyta.shared.presentation.installTestMain
import app.vyta.shared.presentation.removeTestMain
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.ThemeMode
import app.vyta.shared.sync.SkipReason
import app.vyta.shared.sync.SyncError
import app.vyta.shared.sync.SyncLogger
import app.vyta.shared.sync.SyncOutcome
import app.vyta.shared.sync.SyncStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeProfiles : ProfileRepository {
    val plan = MutableStateFlow<SavedPlan?>(null)
    val profile = MutableStateFlow<UserProfile?>(null)

    override fun observeProfile(): Flow<UserProfile?> = profile

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan

    override fun observeHasAnyPlan(): Flow<Boolean> = MutableStateFlow(plan.value != null)

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override fun observePlans(): Flow<List<SavedPlan>> = MutableStateFlow(listOfNotNull(plan.value))

    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal? = SavedGoal(save(profile, plan), profile.updatedAt)

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan = plan
}

private class FakeSync : ProfileSync {
    /** Replays the last value; empty until the first status, like a database that has not answered yet. */
    val statuses = MutableSharedFlow<SyncStatus>(replay = 1)
    var outcome: SyncOutcome = SyncOutcome.Success(pushed = 1, rejected = 0, pulled = 0, more = false)
    var gate: CompletableDeferred<Unit>? = null

    /** What a finished run leaves in the database. */
    var afterSync: SyncStatus? = null
    var syncCalls = 0
    var retryCalls = 0
    var retryResult = RetryResult.DONE

    var status: SyncStatus
        get() = statuses.replayCache.last()
        set(value) {
            statuses.tryEmit(value)
        }

    override fun status(): Flow<SyncStatus> = statuses

    override suspend fun syncNow(): SyncOutcome {
        syncCalls++
        gate?.await()
        afterSync?.let { statuses.emit(it) }
        return outcome
    }

    override suspend fun retryFailed(): RetryResult {
        retryCalls++
        return retryResult
    }
}

/** Counts sign-outs of the real fake repository. */
private class CountingAuth(
    private val inner: FakeAuthRepository,
) : AuthRepository by inner {
    var logouts = 0

    override suspend fun logout() {
        logouts++
        inner.logout()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
// Well inside the shortest progress the sync button shows.
private const val MOMENT_MILLIS = 300L

// Past the shortest progress; short of the one-minute clock tick that never goes idle.
private const val PAST_PROGRESS_MILLIS = 1_000L

class ProfileViewModelTest {
    private val profiles = FakeProfiles()
    private val sync = FakeSync().also { it.status = SyncStatus(0, 0, 0, null, true) }
    private val fakeAuth = FakeAuthRepository().also { it.state.value = SessionState.SignedIn(testUser) }
    private val auth = CountingAuth(fakeAuth)
    private val settings = InMemorySettingsStore()
    private val slots = MutableStateFlow<List<MealSlot>>(emptyList())
    private val clock = MutableClock()
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun TestScope.viewModel(): ProfileViewModel {
        val viewModel =
            ProfileViewModel(
                auth,
                ObserveCurrentPlan(profiles, clock),
                ObserveProfile(profiles),
                settings,
                slots,
                profiles.observePlans(),
                sync,
                clock,
                messages,
                appScope(),
            )
        // The state is only live while somebody collects it.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        return viewModel
    }

    /** The scope that outlives the screen; eager here so a sign-out finishes inside the test. */
    private fun TestScope.appScope() =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    private fun cutPlan() =
        aPlan().copy(
            goalType = GoalType.CUT,
            rateKgPerWeek = -0.5,
            effectiveRateKgPerWeek = -0.5,
            kcalTarget = 2150,
            targetWeightKg = 72.0,
            validFrom = LocalDate(2026, 3, 10),
        )

    private fun body(weight: Double = 78.4) =
        UserProfile(Sex.MALE, 34, LocalDate(2026, 3, 10), 180.0, weight, ActivityLevel.MODERATE, 1L)

    private fun status(
        pending: Int = 0,
        dead: Int = 0,
        parked: Int = 0,
        online: Boolean = true,
    ) = SyncStatus(pending, dead, parked, clock.millis - 5 * 60_000L, online)

    @Test
    fun showsTheAccountThePlanAndTheSettings() =
        runTest {
            profiles.plan.value = cutPlan()
            profiles.profile.value = body()
            settings.setThemeMode(ThemeMode.DARK)
            settings.setAlwaysShowDetailedNutrients(true)

            val state = viewModel().state.value

            assertEquals(AccountInfo("a@b.ru", isAdmin = false), state.account)
            val plan = assertIs<PlanSummary>(state.plan)
            assertEquals(2150, plan.kcalTarget)
            assertEquals(78.4, plan.weightKg)
            // "Вес при расчёте" is dated by the plan in force, not by the age date of the profile.
            assertEquals(LocalDate(2026, 3, 10), plan.weightRecordedOn)
            assertEquals(72.0, plan.targetWeightKg)
            // 6.4 kg at 0.5 kg a week: 13 whole weeks from 2026-03-10.
            assertEquals(LocalDate(2026, 6, 9), plan.expectedGoalDate)
            assertEquals(ThemeMode.DARK, state.themeMode)
            assertTrue(state.loaded)
            assertTrue(state.alwaysShowDetails)
        }

    @Test
    fun theAdminRowIsOnlyForAdmins() =
        runTest {
            fakeAuth.state.value = SessionState.SignedIn(User("u-9", "boss@b.ru", "admin"))

            assertTrue(assertIs<AccountInfo>(viewModel().state.value.account).isAdmin)
        }

    @Test
    fun aMaintainPlanHasNoTargetAndNoDate() =
        runTest {
            profiles.plan.value = aPlan()
            profiles.profile.value = body()

            val plan = assertIs<PlanSummary>(viewModel().state.value.plan)

            assertNull(plan.targetWeightKg)
            assertNull(plan.expectedGoalDate)
        }

    @Test
    fun aFarGoalDateAsksForTheYear() =
        runTest {
            profiles.plan.value = cutPlan().copy(targetWeightKg = 50.0, effectiveRateKgPerWeek = -0.25)
            profiles.profile.value = body()

            assertTrue(assertIs<PlanSummary>(viewModel().state.value.plan).goalDateNeedsYear)
        }

    @Test
    fun choosingAThemeOrTheDetailsSwitchIsStored() =
        runTest {
            val viewModel = viewModel()

            viewModel.onEvent(ProfileEvent.SelectTheme(ThemeMode.LIGHT))
            viewModel.onEvent(ProfileEvent.SetDetails(true))

            assertEquals(ThemeMode.LIGHT, viewModel.state.value.themeMode)
            assertTrue(viewModel.state.value.alwaysShowDetails)
        }

    @Test
    fun theSyncCardFollowsTheStatusLive() =
        runTest {
            sync.status = status()
            val viewModel = viewModel()
            assertEquals(SyncSectionState.Synced(LastSyncAge.Minutes(5)), viewModel.state.value.sync)

            sync.status = status(pending = 3)
            assertEquals(SyncSectionState.Pending(3, LastSyncAge.Minutes(5)), viewModel.state.value.sync)

            sync.status = status(pending = 3, online = false)
            assertEquals(SyncSectionState.Offline(3, LastSyncAge.Minutes(5)), viewModel.state.value.sync)

            sync.status = status(dead = 2)
            assertEquals(SyncSectionState.Failed(2, 0, LastSyncAge.Minutes(5)), viewModel.state.value.sync)
        }

    @Test
    fun syncNowRunsOnceWhileItIsRunning() =
        runTest {
            val viewModel = viewModel()
            sync.gate = CompletableDeferred()

            viewModel.onEvent(ProfileEvent.SyncNow)
            viewModel.onEvent(ProfileEvent.SyncNow)
            assertTrue(viewModel.state.value.syncing)
            sync.gate?.complete(Unit)
            advanceTimeBy(PAST_PROGRESS_MILLIS)

            assertEquals(1, sync.syncCalls)
            assertEquals(false, viewModel.state.value.syncing)
            assertNull(viewModel.state.value.syncNotice)
        }

    @Test
    fun aFailedSyncLeavesANotice() =
        runTest {
            val viewModel = viewModel()
            sync.outcome = SyncOutcome.Failed(SyncError.Network)

            viewModel.onEvent(ProfileEvent.SyncNow)
            advanceTimeBy(PAST_PROGRESS_MILLIS)

            assertEquals(SyncNotice.SYNC_FAILED, viewModel.state.value.syncNotice)
        }

    @Test
    fun aSyncThatFailsAtOnceStillShowsProgressForAMoment() =
        runTest {
            val viewModel = viewModel()
            sync.outcome = SyncOutcome.Failed(SyncError.Network)

            viewModel.onEvent(ProfileEvent.SyncNow)
            advanceTimeBy(MOMENT_MILLIS)
            assertTrue(viewModel.state.value.syncing)
            assertNull(viewModel.state.value.syncNotice)

            advanceTimeBy(PAST_PROGRESS_MILLIS)
            assertEquals(false, viewModel.state.value.syncing)
            assertEquals(SyncNotice.SYNC_FAILED, viewModel.state.value.syncNotice)
        }

    @Test
    fun retryPutsTheFailedOpsBackAndTellsTheUser() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(dead = 2)

            messages.messages.test {
                viewModel.onEvent(ProfileEvent.RetryFailed)
                assertEquals(UserMessage.SyncRetried, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals(1, sync.retryCalls)
            assertEquals(false, viewModel.state.value.retrying)
        }

    @Test
    fun aRetryThatCouldNotBeStoredTellsTheUserInsteadOfSayingNothing() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(dead = 2)
            sync.retryResult = RetryResult.FAILED

            viewModel.onEvent(ProfileEvent.RetryFailed)
            advanceTimeBy(PAST_PROGRESS_MILLIS)

            assertEquals(SyncNotice.RETRY_FAILED, viewModel.state.value.syncNotice)
            assertEquals(false, viewModel.state.value.retrying)
        }

    @Test
    fun theNavigationButtonsEmitEffects() =
        runTest {
            val viewModel = viewModel()

            viewModel.effects.test {
                viewModel.onEvent(ProfileEvent.EditGoal)
                viewModel.onEvent(ProfileEvent.ChangePassword)
                viewModel.onEvent(ProfileEvent.OpenAdmin)
                assertEquals(ProfileEffect.EditGoal, awaitItem())
                assertEquals(ProfileEffect.ChangePassword, awaitItem())
                assertEquals(ProfileEffect.Admin, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Sign out -----------------------------------------------------------------------------------------------

    @Test
    fun signingOutWithEverythingSentAsksNothing() =
        runTest {
            val viewModel = viewModel()

            viewModel.onEvent(ProfileEvent.SignOutClicked)

            // Nothing unsent: a plain confirmation, and only its button signs out.
            assertEquals(SignOutDialog.Clean, viewModel.state.value.signOut)
            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
            viewModel.onEvent(ProfileEvent.SignOutWithoutSending)
            assertEquals(SessionState.SignedOut, fakeAuth.state.value)
        }

    @Test
    fun signingOutWithUnsentChangesWarnsFirstAndOffersToSend() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)

            viewModel.onEvent(ProfileEvent.SignOutClicked)

            assertEquals(SignOutDialog.CanSend(3, sendFailed = false), viewModel.state.value.signOut)
            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)

            viewModel.onEvent(ProfileEvent.DismissSignOut)
            assertNull(viewModel.state.value.signOut)
            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
        }

    @Test
    fun anyKindOfUnsyncedOpWarns() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(parked = 1)

            viewModel.onEvent(ProfileEvent.SignOutClicked)

            assertEquals(SignOutDialog.Unsendable(1), viewModel.state.value.signOut)
        }

    @Test
    fun offlineTheDialogOnlyOffersToStayOrLeaveWithoutSending() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3, online = false)

            viewModel.onEvent(ProfileEvent.SignOutClicked)
            viewModel.onEvent(ProfileEvent.SendAndSignOut)

            assertEquals(SignOutDialog.Offline(3), viewModel.state.value.signOut)
            assertEquals(0, sync.syncCalls)
        }

    @Test
    fun leavingWithoutSendingSignsOut() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)
            viewModel.onEvent(ProfileEvent.SignOutClicked)

            viewModel.onEvent(ProfileEvent.SignOutWithoutSending)

            assertEquals(SessionState.SignedOut, fakeAuth.state.value)
            assertEquals(0, sync.syncCalls)
        }

    @Test
    fun sendAndSignOutShowsSendingThenSignsOutWhenTheServerAcceptedEverything() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            sync.gate = CompletableDeferred()
            sync.afterSync = status()

            viewModel.onEvent(ProfileEvent.SendAndSignOut)
            viewModel.onEvent(ProfileEvent.SendAndSignOut)
            assertEquals(SignOutDialog.Sending(3), viewModel.state.value.signOut)
            sync.gate?.complete(Unit)

            assertEquals(1, sync.syncCalls)
            assertEquals(SessionState.SignedOut, fakeAuth.state.value)
        }

    @Test
    fun ifSendingDidNotWorkTheUserStaysAndIsToldSo() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            sync.outcome = SyncOutcome.Failed(SyncError.Network)

            viewModel.onEvent(ProfileEvent.SendAndSignOut)

            assertEquals(SignOutDialog.CanSend(3, sendFailed = true), viewModel.state.value.signOut)
            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
        }

    @Test
    fun whatIsLeftInTheDatabaseDecidesNotTheReportOfTheRun() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 1, dead = 1)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            // The run reports success, but one refused change is still there.
            sync.afterSync = status(dead = 1)

            viewModel.onEvent(ProfileEvent.SendAndSignOut)

            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
            assertEquals(SignOutDialog.Unsendable(1), viewModel.state.value.signOut)
        }

    @Test
    fun aSkippedSyncIsNotASuccess() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            sync.outcome = SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH)

            viewModel.onEvent(ProfileEvent.SendAndSignOut)

            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
        }

    @Test
    fun cancellingWhileSendingClosesTheDialogAndTheFinishedSendNoLongerSignsOut() =
        runTest {
            val viewModel = viewModel()
            sync.status = status(pending = 3)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            sync.gate = CompletableDeferred()
            sync.afterSync = status()
            viewModel.onEvent(ProfileEvent.SendAndSignOut)
            assertEquals(SignOutDialog.Sending(3), viewModel.state.value.signOut)

            viewModel.onEvent(ProfileEvent.DismissSignOut)
            assertNull(viewModel.state.value.signOut)
            sync.gate?.complete(Unit)

            assertEquals(1, sync.syncCalls, "the send itself carries on")
            assertEquals(SessionState.SignedIn(testUser), fakeAuth.state.value)
            assertEquals(0, auth.logouts)
        }

    @Test
    fun aTapBeforeTheFirstStatusNeverSignsOut() =
        runTest {
            val fresh = FakeSync()
            val viewModel =
                ProfileViewModel(
                    auth,
                    ObserveCurrentPlan(profiles, clock),
                    ObserveProfile(profiles),
                    settings,
                    slots,
                    profiles.observePlans(),
                    fresh,
                    clock,
                    messages,
                    appScope(),
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
            assertEquals(false, viewModel.state.value.loaded)

            viewModel.onEvent(ProfileEvent.SignOutClicked)

            assertNull(viewModel.state.value.signOut)
            assertEquals(0, auth.logouts)

            fresh.status = status(pending = 1)
            assertEquals(true, viewModel.state.value.loaded)
            viewModel.onEvent(ProfileEvent.SignOutClicked)
            assertEquals(SignOutDialog.CanSend(1, sendFailed = false), viewModel.state.value.signOut)
        }

    @Test
    fun aDoubleTapSignsOutOnce() =
        runTest {
            val viewModel = viewModel()

            viewModel.onEvent(ProfileEvent.SignOutClicked)
            viewModel.onEvent(ProfileEvent.SignOutWithoutSending)
            viewModel.onEvent(ProfileEvent.SignOutWithoutSending)

            assertEquals(1, auth.logouts)
        }

    @Test
    fun theNutritionCardShowsWaterMealsAndReminderCounts() =
        runTest {
            val viewModel = viewModel()
            slots.value = DefaultMealSlot.defaults.mapIndexed { index, slot -> slot.copy(hidden = index == 3) }
            settings.setWaterGoalMl(2500)
            settings.setReminders(
                ReminderSettings()
                    .withMeal("breakfast", ReminderConfig(enabled = true))
                    .withMeal("snack", ReminderConfig(enabled = true))
                    .copy(weighIn = ReminderConfig(enabled = true)),
            )

            val state = viewModel.state.value
            assertEquals(2500, state.waterGoalMl)
            assertEquals(listOf("Завтрак", "Обед", "Ужин"), state.mealNames)
            // The hidden snack does not count: breakfast and the weigh-in of three meals plus the weigh-in.
            assertEquals(ReminderSummary(enabled = 2, total = 4), state.reminders)
        }

    @Test
    fun rowsOpenTheirScreens() =
        runTest {
            val viewModel = viewModel()
            viewModel.effects.test {
                listOf(
                    ProfileEvent.EditProtein to ProfileEffect.EditProtein,
                    ProfileEvent.EditWater to ProfileEffect.EditWater,
                    ProfileEvent.OpenMeals to ProfileEffect.Meals,
                    ProfileEvent.OpenReminders to ProfileEffect.Reminders,
                    ProfileEvent.OpenExport to ProfileEffect.Export,
                    ProfileEvent.OpenAbout to ProfileEffect.About,
                    ProfileEvent.DeleteAccount to ProfileEffect.DeleteAccount,
                    ProfileEvent.OpenProgress to ProfileEffect.Progress,
                ).forEach { (event, effect) ->
                    viewModel.onEvent(event)
                    assertEquals(effect, awaitItem())
                }
            }
        }
}

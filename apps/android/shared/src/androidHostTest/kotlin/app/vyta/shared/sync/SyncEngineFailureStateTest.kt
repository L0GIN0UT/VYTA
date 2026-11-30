@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the engine leaves in `sync_state` for the screens that wait for it (LAST_FAILURE, the pull flags). */
class SyncEngineFailureStateTest : DbTest() {
    private val api = ScriptedSyncApi()
    private val auth = FakeAuthRepository()
    private val logger = RecordingSyncLogger()

    private fun engine(
        appVersion: String = "1.0",
        state: SyncStateStore = env.syncState,
        profileBackfill: suspend () -> Unit = {},
    ) = SyncEngine(
        auth,
        env.guard,
        api,
        OutboxPusher(env.database, api, Dispatchers.Unconfined),
        PullApplier(env.database, Dispatchers.Unconfined, logger),
        state,
        logger,
        env.clock,
        SyncLock(),
        RequeueDeadOps(env.database, Dispatchers.Unconfined),
        appVersion,
        profileBackfill = profileBackfill,
    )

    private suspend fun signIn() {
        env.guard.onLogin("user-1")
        auth.signIn("user-1")
    }

    private fun emptyPage() = SyncResult.Success(PullResponse(emptyList(), "c-1", false))

    @Test
    fun aFailedRunRecordsTheErrorClassName() =
        runTest {
            signIn()
            api.pullHandler = { _, _ -> SyncResult.Failure(SyncError.Network) }

            assertIs<SyncOutcome.Failed>(engine().sync())

            assertEquals("Network", env.syncState.get(SyncStateStore.LAST_FAILURE))
        }

    @Test
    fun aRunDuringAPauseRecordsTheFailureWithoutExtendingThePause() =
        runTest {
            signIn()
            val until = (env.clock.nowMillis() + 60_000).toString()
            env.syncState.set(SyncStateStore.NOT_BEFORE, until)

            assertEquals(SyncOutcome.Failed(SyncError.RateLimited(60)), engine().sync())

            assertEquals("RateLimited", env.syncState.get(SyncStateStore.LAST_FAILURE))
            assertEquals(until, env.syncState.get(SyncStateStore.NOT_BEFORE))
            assertEquals(0, api.pulls.size)
        }

    @Test
    fun aSuccessfulRunClearsTheFailureAndStampsTheTime() =
        runTest {
            signIn()
            env.syncState.set(SyncStateStore.LAST_FAILURE, "Network")
            api.pullHandler = { _, _ -> emptyPage() }

            assertIs<SyncOutcome.Success>(engine().sync())

            assertNull(env.syncState.get(SyncStateStore.LAST_FAILURE))
            assertEquals(env.clock.nowMillis().toString(), env.syncState.get(SyncStateStore.LAST_SUCCESS_AT))
        }

    @Test
    fun aStorageFailureIsRecordedAndAFailingRecordDoesNotCrashTheRun() =
        runTest {
            signIn()
            api.pullHandler = { _, _ -> error("disk full") }

            assertIs<SyncOutcome.Failed>(engine().sync())
            assertEquals("Storage", env.syncState.get(SyncStateStore.LAST_FAILURE))

            val broken =
                object : SyncStateStore by env.syncState {
                    override suspend fun set(key: String, value: String) {
                        if (key == SyncStateStore.LAST_FAILURE) error("cannot write")
                        env.syncState.set(key, value)
                    }
                }
            val outcome = engine(state = broken).sync()

            assertEquals(SyncError.Storage("IllegalStateException"), (outcome as SyncOutcome.Failed).error)
        }

    @Test
    fun theReRunAfterAnUpgradeClearsTheInitialPullFlagSoTheRestoringScreenWaits() =
        runTest {
            signIn()
            env.syncState.set(SyncStateStore.APP_VERSION, "1.0")
            env.syncState.set(SyncStateStore.PULL_SKIPPED, "1")
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")
            var flagDuringPull: String? = "unset"
            api.pullHandler = { _, _ ->
                flagDuringPull = runBlocking { env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE) }
                emptyPage()
            }

            engine(appVersion = "2.0").sync()

            assertNull(flagDuringPull)
            assertEquals("1", env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE), "set again by the full pull")
        }

    @Test
    fun theUpgradeStepCanRunAtBootstrapAndClearsTheFlagBeforeAnySync() =
        runTest {
            env.syncState.set(SyncStateStore.APP_VERSION, "1.0")
            env.syncState.set(SyncStateStore.PULL_SKIPPED, "1")
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")

            engine(appVersion = "2.0").requeueAfterUpgrade()

            assertNull(env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE))
            assertNull(env.syncState.get(SyncStateStore.PULL_CURSOR))
            assertEquals("2.0", env.syncState.get(SyncStateStore.APP_VERSION))
            assertEquals(0, api.pulls.size, "no network call: this is bookkeeping only")
        }

    @Test
    fun aPendingBackfillIsRetriedBeforeThePushAndTheMarkerIsRemoved() =
        runTest {
            signIn()
            env.syncState.set(SyncStateStore.PROFILE_BACKFILL_PENDING, "1")
            var calls = 0
            api.pullHandler = { _, _ -> emptyPage() }

            engineWithBackfill { calls++ }.sync()
            engineWithBackfill { calls++ }.sync()

            assertEquals(1, calls)
            assertNull(env.syncState.get(SyncStateStore.PROFILE_BACKFILL_PENDING))
        }

    @Test
    fun aBackfillThatFailsAgainKeepsTheMarkerAndTheRunGoesOn() =
        runTest {
            signIn()
            env.syncState.set(SyncStateStore.PROFILE_BACKFILL_PENDING, "1")
            api.pullHandler = { _, _ -> emptyPage() }

            val outcome = engineWithBackfill { throw IllegalStateException("locked") }.sync()

            assertIs<SyncOutcome.Success>(outcome)
            assertEquals("1", env.syncState.get(SyncStateStore.PROFILE_BACKFILL_PENDING))
            assertTrue(logger.messages.any { "profile backfill" in it })
        }

    private fun engineWithBackfill(profileBackfill: suspend () -> Unit) = engine(profileBackfill = profileBackfill)
}

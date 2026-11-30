@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest : DbTest() {
    private val api = ScriptedSyncApi()
    private val auth = FakeAuthRepository()
    private val logger = RecordingSyncLogger()

    private val lock = SyncLock()
    private val requeue = RequeueDeadOps(env.database, Dispatchers.Unconfined)

    private fun engine(
        maxPullPages: Int = SyncEngine.MAX_PULL_PAGES_PER_RUN,
        appVersion: String = "1.0",
        server: SyncApi = api,
        authRepo: AuthRepository = auth,
    ) = SyncEngine(
        authRepo,
        env.guard,
        server,
        OutboxPusher(env.database, server, Dispatchers.Unconfined),
        PullApplier(env.database, Dispatchers.Unconfined, logger),
        env.syncState,
        logger,
        env.clock,
        lock,
        requeue,
        appVersion,
        maxPullPages = maxPullPages,
    )

    private suspend fun signInAsOwner(userId: String = "user-1") {
        env.guard.onLogin(userId)
        auth.signIn(userId)
    }

    private fun emptyPage(cursor: String, hasMore: Boolean = false) =
        SyncResult.Success(PullResponse(emptyList(), cursor, hasMore))

    @Test
    fun signedOutMakesNoHttpCalls() =
        runTest {
            assertEquals(SyncOutcome.Skipped(SkipReason.NOT_SIGNED_IN), engine().sync())
            assertEquals(0, api.pushes.size + api.pulls.size)
        }

    @Test
    fun signedInWithoutOwnershipOrWithAnotherOwnerMakesNoHttpCalls() =
        runTest {
            auth.signIn("user-1")
            assertEquals(SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH), engine().sync())

            env.guard.onLogin("someone-else")
            assertEquals(SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH), engine().sync())
            assertEquals(0, api.pushes.size + api.pulls.size)
        }

    @Test
    fun pushesThenPullsAndMarksTheInitialPullComplete() =
        runTest {
            signInAsOwner()
            env.diary.addWater(DAY, 250)
            api.pullHandler = { _, _ -> emptyPage("c-1") }

            val outcome = engine().sync()

            assertEquals(SyncOutcome.Success(pushed = 1, rejected = 0, pulled = 0, more = false), outcome)
            assertEquals(1, api.pushes.size)
            assertEquals(listOf<Pair<String?, Int>>(null to SyncEngine.PULL_LIMIT), api.pulls)
            assertEquals("c-1", env.syncState.get(SyncStateStore.PULL_CURSOR))
            assertEquals("1", env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE))
            assertEquals(0, env.outbox().size)
        }

    @Test
    fun aSuccessfulRunRecordsWhenItFinishedAndAFailedOneKeepsTheOldTime() =
        runTest {
            signInAsOwner()
            api.pullHandler = { _, _ -> emptyPage("c-1") }
            env.clock.millis = 5_000L
            engine().sync()
            assertEquals("5000", env.syncState.get(SyncStateStore.LAST_SUCCESS_AT))

            env.clock.millis = 9_000L
            api.pullHandler = { _, _ -> SyncResult.Failure(SyncError.Network) }
            engine().sync()

            assertEquals("5000", env.syncState.get(SyncStateStore.LAST_SUCCESS_AT))
        }

    @Test
    fun pullsPageAfterPageResumingFromTheSavedCursor() =
        runTest {
            signInAsOwner()
            api.pullHandler = { cursor, _ ->
                when (cursor) {
                    null -> emptyPage("c-1", hasMore = true)
                    "c-1" -> emptyPage("c-2", hasMore = true)
                    else -> emptyPage("c-3")
                }
            }

            engine().sync()

            assertEquals(listOf<String?>(null, "c-1", "c-2"), api.pulls.map { it.first })
            assertEquals("c-3", env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun pageCapStopsEarlyWithMoreAndWithoutMarkingTheInitialPullComplete() =
        runTest {
            signInAsOwner()
            api.pullHandler = { cursor, _ -> emptyPage((cursor ?: "c") + "+", hasMore = true) }

            val outcome = engine(maxPullPages = 3).sync()

            assertEquals(SyncOutcome.Success(0, 0, 0, more = true), outcome)
            assertEquals(3, api.pulls.size)
            assertNull(env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE))

            api.pullHandler = { _, _ -> emptyPage("done") }
            engine().sync()
            assertEquals("1", env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE))
        }

    @Test
    fun cursorResetRestartsFromTheBeginningOnceAndForgetsTheInitialPull() =
        runTest {
            signInAsOwner()
            env.syncState.set(SyncStateStore.PULL_CURSOR, "stale")
            env.syncState.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")
            api.pullHandler = { cursor, _ ->
                if (cursor == "stale") SyncResult.Failure(SyncError.CursorReset) else emptyPage("fresh")
            }

            val outcome = engine().sync()

            assertIs<SyncOutcome.Success>(outcome)
            assertEquals(listOf<String?>("stale", null), api.pulls.map { it.first })
            assertEquals("fresh", env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun aSecondCursorResetIsReportedInsteadOfLooping() =
        runTest {
            signInAsOwner()
            api.pullHandler = { _, _ -> SyncResult.Failure(SyncError.CursorReset) }
            assertEquals(SyncOutcome.Failed(SyncError.CursorReset), engine().sync())
            assertEquals(2, api.pulls.size)
        }

    @Test
    fun aPushFailureSkipsThePull() =
        runTest {
            signInAsOwner()
            env.diary.addWater(DAY, 250)
            api.pushHandler = { SyncResult.Failure(SyncError.Network) }

            assertEquals(SyncOutcome.Failed(SyncError.Network), engine().sync())
            assertEquals(0, api.pulls.size)
        }

    @Test
    fun pullFailuresAreReportedAndKeepTheCursor() =
        runTest {
            signInAsOwner()
            env.syncState.set(SyncStateStore.PULL_CURSOR, "keep")
            api.pullHandler = { _, _ -> SyncResult.Failure(SyncError.RateLimited(30)) }

            assertEquals(SyncOutcome.Failed(SyncError.RateLimited(30)), engine().sync())
            assertEquals("keep", env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun ownerChangingDuringTheRunStopsBeforeWritingThePage() =
        runTest {
            signInAsOwner()
            api.pullHandler = { _, _ ->
                env.database.appMetaQueries.upsert("owner_user_id", "intruder")
                emptyPage("c-1")
            }

            assertEquals(SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH), engine().sync())
            assertNull(env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun aLocalDatabaseFailureBecomesAFailedOutcomeAndIsLoggedWithoutDetails() =
        runTest {
            signInAsOwner()
            val change =
                PullChangeDto(
                    "recipe",
                    "r1",
                    "op",
                    JsonObject(emptyMap()),
                )
            api.pullHandler = { _, _ -> SyncResult.Success(PullResponse(listOf(change), "c", false)) }
            env.driver.execute(null, "DROP TABLE sync_state", 0)

            val outcome = engine().sync()

            assertIs<SyncError.Storage>((outcome as SyncOutcome.Failed).error)
            // The failure itself, then the (also failing) attempt to record it: class names only, no details.
            assertEquals(2, logger.messages.size)
            assertTrue(logger.messages.first().startsWith("sync aborted by a local failure: "))
            assertTrue(logger.messages.last().startsWith("could not record the sync failure: "))
        }

    @Test
    fun concurrentSyncCallsAreSerialised() =
        runTest {
            signInAsOwner()
            var running = 0
            var maxRunning = 0
            val release = CompletableDeferred<Unit>()
            api.pullHandler = { _, _ -> emptyPage("c") }
            val slowApi =
                object : SyncApi by api {
                    override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> {
                        running++
                        maxRunning = maxOf(maxRunning, running)
                        release.await()
                        running--
                        return api.pull(cursor, limit)
                    }
                }
            val shared = engine(server = slowApi)

            val runs = (1..3).map { async { shared.sync() } }
            // Let every caller reach the engine first: only the lock keeps two of them out of pull().
            runCurrent()
            assertEquals(1, running)
            release.complete(Unit)
            runs.awaitAll()

            assertEquals(1, maxRunning)
            assertEquals(3, api.pulls.size)
        }

    @Test
    fun aLogoutDuringTheRunStopsTheNextPushAndSkips() =
        runTest {
            signInAsOwner()
            repeat(120) { env.diary.addWater(DAY, 100) }
            api.pushHandler = { ops ->
                auth.signOut()
                SyncResult.Success(allApplied(ops))
            }

            assertEquals(SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH), engine().sync())

            assertEquals(1, api.pushes.size, "no second batch after the session ended")
            assertEquals(0, api.pulls.size)
        }

    @Test
    fun anAppUpgradeRequeuesParkedOpsOnceButNotOnTheFirstRun() =
        runTest {
            signInAsOwner()
            env.diary.addWater(DAY, 100)
            val opId = env.outbox().single().op_id
            api.pushHandler = { SyncResult.Success(PushResponse(listOf(result(opId, "rejected", "unknown_entity")))) }
            engine(appVersion = "1.0").sync()
            assertEquals("parked", env.outbox().single().status)

            engine(appVersion = "1.0").sync()
            assertEquals("parked", env.outbox().single().status, "same version: stays parked")

            api.pushHandler = { ops -> SyncResult.Success(allApplied(ops)) }
            engine(appVersion = "1.1").sync()
            assertEquals(0, env.outbox().size, "new version: requeued, pushed and acknowledged")
        }

    @Test
    fun anUpgradeAfterSkippedRowsPullsEverythingAgain() =
        runTest {
            signInAsOwner()
            engine(appVersion = "1.0").sync()
            env.syncState.set(SyncStateStore.PULL_CURSOR, "c-9")
            env.syncState.set(SyncStateStore.PULL_SKIPPED, "1")
            api.pulls.clear()

            engine(appVersion = "1.0").sync()
            assertEquals("c-9", api.pulls.single().first, "same version: normal incremental pull")

            api.pulls.clear()
            engine(appVersion = "1.1").sync()

            assertNull(api.pulls.first().first, "new version with skipped rows: pull from the start")
            assertNull(env.syncState.get(SyncStateStore.PULL_SKIPPED))
        }

    @Test
    fun aRetryAfterPausesEveryLaterRunUntilItHasPassed() =
        runTest {
            signInAsOwner()
            env.diary.addWater(DAY, 100)
            api.pushHandler = { SyncResult.Failure(SyncError.Server(503, 120)) }

            assertEquals(SyncOutcome.Failed(SyncError.Server(503, 120)), engine().sync())
            assertEquals(1, api.pushes.size)

            env.clock.millis += 60_000
            assertEquals(SyncOutcome.Failed(SyncError.RateLimited(60)), engine().sync())
            assertEquals(1, api.pushes.size, "no request while the server asked us to wait")

            env.clock.millis += 61_000
            api.pushHandler = { ops -> SyncResult.Success(allApplied(ops)) }
            assertIs<SyncOutcome.Success>(engine().sync())
            assertNull(env.syncState.get(SyncStateStore.NOT_BEFORE))
        }

    @Test
    fun theEngineWaitsForTheSessionToBeRestoredBeforeLookingAtIt() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val lateAuth = FakeAuthRepository(restored = gate)
            env.guard.onLogin("user-1")
            val run = async { engine(authRepo = lateAuth).sync() }
            runCurrent()
            assertEquals(0, api.pulls.size)

            lateAuth.signIn("user-1")
            gate.complete(Unit)

            assertIs<SyncOutcome.Success>(run.await())
        }

    @Test
    fun outcomesMapToWorkDecisions() {
        fun decision(outcome: SyncOutcome) = outcome.toWorkDecision()
        assertEquals(SyncWorkDecision.Done, decision(SyncOutcome.Success(1, 0, 2, more = false)))
        assertEquals(SyncWorkDecision.Continue, decision(SyncOutcome.Success(1, 0, 2, more = true)))
        assertEquals(SyncWorkDecision.Done, decision(SyncOutcome.Skipped(SkipReason.NOT_SIGNED_IN)))
        assertEquals(SyncWorkDecision.Done, decision(SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH)))
        assertEquals(SyncWorkDecision.Done, decision(SyncOutcome.Failed(SyncError.Unauthorized)))
        assertEquals(SyncWorkDecision.Retry, decision(SyncOutcome.Failed(SyncError.Network)))
        assertEquals(SyncWorkDecision.Retry, decision(SyncOutcome.Failed(SyncError.Server(500))))
        assertEquals(SyncWorkDecision.Retry, decision(SyncOutcome.Failed(SyncError.Protocol("x"))))
        assertEquals(SyncWorkDecision.Retry, decision(SyncOutcome.Failed(SyncError.Storage("x"))))
    }

    @Test
    fun retryAfterIsHonouredWithAFloorAndACeiling() {
        fun decision(error: SyncError) = SyncOutcome.Failed(error).toWorkDecision()
        assertEquals(SyncWorkDecision.RetryAfter(120), decision(SyncError.RateLimited(120)))
        assertEquals(SyncWorkDecision.RetryAfter(MIN_RETRY_AFTER_SECONDS), decision(SyncError.RateLimited(1)))
        assertEquals(SyncWorkDecision.RetryAfter(MIN_RETRY_AFTER_SECONDS), decision(SyncError.RateLimited(null)))
        assertEquals(SyncWorkDecision.RetryAfter(300), decision(SyncError.Server(503, 300)))
        assertEquals(SyncWorkDecision.RetryAfter(MAX_RETRY_AFTER_SECONDS), decision(SyncError.Server(503, 10_000_000)))
    }

    @Test
    fun retryAfterHeaderIsParsedAsSecondsOrHttpDate() {
        val now = 1_800_000_000_000L
        assertEquals(42L, parseRetryAfter("42", now))
        assertEquals(0L, parseRetryAfter("-5", now))
        assertEquals(null, parseRetryAfter(null, now))
        assertEquals(null, parseRetryAfter("soon", now))
        val inTwoMinutes = "Fri, 15 Jan 2027 08:02:00 GMT"
        val base = 1_800_000_000_000L // 2027-01-15T08:00:00Z
        assertEquals(120L, parseRetryAfter(inTwoMinutes, base))
        assertEquals(0L, parseRetryAfter(inTwoMinutes, base + 600_000))
        assertEquals(SyncError.Server(503, 7), mapSyncProblem(503, "sync_unavailable", 7))
        assertEquals(SyncError.RateLimited(9), mapSyncProblem(429, "sync_busy", 9))
    }
}

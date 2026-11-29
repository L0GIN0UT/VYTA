@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.auth.AuthFixture
import app.vyta.shared.auth.InMemoryTokenStore
import app.vyta.shared.auth.json
import app.vyta.shared.auth.sessionJson
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountChangeTest : DbTest() {
    @Test
    fun aLoginCancelsTheRunningSyncAndTouchesTheGuardOnlyAfterItStopped() =
        runTest {
            val journal = mutableListOf<String>()
            val lock = SyncLock()
            val fixture = AuthFixture(InMemoryTokenStore(), journal, lock = lock) { json(sessionJson("acc", "ref")) }
            val syncAuth = FakeAuthRepository()
            env.guard.onLogin("user-0")
            syncAuth.signIn("user-0")
            val pulling = CompletableDeferred<Unit>()
            val hanging =
                object : SyncApi {
                    override suspend fun push(ops: List<PushOpDto>) = SyncResult.Success(allApplied(ops))

                    override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> {
                        pulling.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            journal += "pull-cancelled"
                        }
                    }
                }
            val logger = RecordingSyncLogger()
            val engine =
                SyncEngine(
                    syncAuth,
                    env.guard,
                    hanging,
                    OutboxPusher(env.database, hanging, Dispatchers.Unconfined),
                    PullApplier(env.database, Dispatchers.Unconfined, logger),
                    env.syncState,
                    logger,
                    env.clock,
                    lock,
                    RequeueDeadOps(env.database, Dispatchers.Unconfined),
                    "1.0",
                )

            val sync = async { engine.sync() }
            pulling.await()
            val login = async { fixture.repository.login("a@b.ru", "x") }

            assertEquals(SyncOutcome.Skipped(SkipReason.ACCOUNT_CHANGED), sync.await())
            login.await()
            assertEquals(listOf("pull-cancelled", "onLogin(u-1)", "requestSync"), journal)
        }

    @Test
    fun aCancelledCallerStillPropagatesItsCancellation() =
        runTest {
            val lock = SyncLock()
            val started = CompletableDeferred<Unit>()
            val job =
                async {
                    lock.runCancellable<String> {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
            started.await()
            job.cancel()
            val outcome = runCatching { job.await() }
            assertEquals(true, outcome.isFailure)
        }
}

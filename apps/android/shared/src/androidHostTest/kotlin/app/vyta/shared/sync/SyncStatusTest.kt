package app.vyta.shared.sync

import app.cash.turbine.test
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncStatusTest : DbTest() {
    private val online = MutableStateFlow(true)
    private val network =
        object : NetworkMonitor {
            override val isOnline = online
        }
    private val scheduler = RecordingSyncScheduler(mutableListOf())
    private val observe = ObserveSyncStatus(env.database, network, Dispatchers.Unconfined)
    private val retry = RetryUnsynced(RequeueDeadOps(env.database, Dispatchers.Unconfined), scheduler)

    @Test
    fun aFreshDatabaseHasNothingToSyncAndNoSuccessYet() =
        runTest {
            assertEquals(
                SyncStatus(pending = 0, dead = 0, parked = 0, lastSuccessAt = null, online = true),
                observe().first(),
            )
        }

    @Test
    fun countsPendingAndDeadOrParkedOpsSeparately() =
        runTest {
            env.diary.addWater(DAY, 100)
            env.diary.addWater(DAY, 200)
            env.diary.addWater(DAY, 300)
            val ops = env.outbox()
            env.database.outboxQueries.markDead(ops[0].op_id)
            env.database.outboxQueries.parkWithError("unknown_entity", ops[1].op_id)

            val status = observe().first()

            assertEquals(1, status.pending)
            assertEquals(1, status.dead)
            assertEquals(1, status.parked)
        }

    @Test
    fun readsTheLastSuccessTimeAndTheNetworkState() =
        runTest {
            env.syncState.set(SyncStateStore.LAST_SUCCESS_AT, "1234")
            online.value = false

            val status = observe().first()

            assertEquals(1234L, status.lastSuccessAt)
            assertEquals(false, status.online)
        }

    @Test
    fun anUnreadableLastSuccessTimeIsTreatedAsNever() =
        runTest {
            env.syncState.set(SyncStateStore.LAST_SUCCESS_AT, "garbage")

            assertNull(observe().first().lastSuccessAt)
        }

    @Test
    fun theStatusFollowsWritesAndConnectivityLive() =
        runTest {
            observe().test {
                assertEquals(0, awaitItem().pending)
                env.diary.addWater(DAY, 250)
                assertEquals(1, expectMostRecentItem().pending)
                online.value = false
                assertEquals(false, awaitItem().online)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun retryPutsOnlyDeadOpsBackAndLeavesParkedOnesForTheUpgrade() =
        runTest {
            env.diary.addWater(DAY, 100)
            env.diary.addWater(DAY, 200)
            val ops = env.outbox()
            env.database.outboxQueries.markDeadWithError("server_422", ops[0].op_id)
            env.database.outboxQueries.parkWithError("unknown_entity", ops[1].op_id)

            retry()

            val status = observe().first()
            assertEquals(SyncStatus(pending = 1, dead = 0, parked = 1, lastSuccessAt = null, online = true), status)
            assertEquals(1, scheduler.syncRequests)
        }
}

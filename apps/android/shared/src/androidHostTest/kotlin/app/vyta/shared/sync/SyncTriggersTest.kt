@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SyncTriggersTest : DbTest() {
    private val scheduler = RecordingSyncScheduler()

    @Test
    fun aBurstOfWritesProducesOneSyncRequestAfterTheDebounce() =
        runTest {
            val trigger =
                OutboxSyncTrigger(env.database, scheduler, backgroundScope, UnconfinedTestDispatcher(testScheduler))
            trigger.start()
            trigger.start()
            runCurrent()
            assertEquals(0, scheduler.syncRequests, "an empty outbox requests nothing")

            repeat(5) {
                env.diary.addWater(DAY, 100)
                advanceTimeBy(1_000)
            }
            assertEquals(0, scheduler.syncRequests)

            advanceTimeBy(OutboxSyncTrigger.DEBOUNCE_MILLIS + 1)
            runCurrent()
            assertEquals(1, scheduler.syncRequests)
            trigger.stop()
        }

    @Test
    fun failureBookkeepingDoesNotRetriggerTheSync() =
        runTest {
            val trigger =
                OutboxSyncTrigger(env.database, scheduler, backgroundScope, UnconfinedTestDispatcher(testScheduler))
            trigger.start()
            env.diary.addWater(DAY, 100)
            advanceTimeBy(OutboxSyncTrigger.DEBOUNCE_MILLIS + 1)
            runCurrent()
            assertEquals(1, scheduler.syncRequests)

            val opId = env.outbox().single().op_id
            repeat(5) { env.database.outboxQueries.recordFailure("network", opId) }
            advanceTimeBy(OutboxSyncTrigger.DEBOUNCE_MILLIS * 3)
            runCurrent()
            assertEquals(1, scheduler.syncRequests, "same pending count: no new request")
            trigger.stop()
        }

    @Test
    fun stoppedTriggerRequestsNothing() =
        runTest {
            val trigger =
                OutboxSyncTrigger(env.database, scheduler, backgroundScope, UnconfinedTestDispatcher(testScheduler))
            trigger.start()
            trigger.stop()
            env.diary.addWater(DAY, 100)
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(0, scheduler.syncRequests)
        }

    @Test
    fun periodicSyncIsScheduledOnSignInAndCancelledOnLogout() =
        runTest {
            val auth = FakeAuthRepository()
            val trigger =
                OutboxSyncTrigger(env.database, scheduler, backgroundScope, UnconfinedTestDispatcher(testScheduler))
            SyncLifecycle(auth, trigger, scheduler, backgroundScope).start()
            runCurrent()
            assertEquals(0, scheduler.periodicRequests)

            auth.signIn("user-1")
            runCurrent()
            assertEquals(1, scheduler.periodicRequests)

            auth.signIn("user-1")
            runCurrent()
            assertEquals(1, scheduler.periodicRequests, "same session does not reschedule")

            val cancelsBefore = scheduler.cancellations
            auth.signOut()
            runCurrent()
            assertEquals(cancelsBefore + 1, scheduler.cancellations)

            env.diary.addWater(DAY, 100)
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(0, scheduler.syncRequests, "trigger stopped on logout")
        }

    @Test
    fun workSpecIsPinned() {
        assertEquals("vyta-sync-periodic", SyncWorkSpec.PERIODIC_NAME)
        assertEquals("vyta-sync-now", SyncWorkSpec.NOW_NAME)
        assertEquals(1L, SyncWorkSpec.PERIODIC_INTERVAL_HOURS)
        assertEquals(30L, SyncWorkSpec.BACKOFF_SECONDS)
    }
}

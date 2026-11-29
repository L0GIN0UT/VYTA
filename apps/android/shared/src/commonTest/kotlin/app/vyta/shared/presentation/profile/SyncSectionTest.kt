package app.vyta.shared.presentation.profile

import app.vyta.shared.sync.SyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncSectionTest {
    private val now = 10_000_000L
    private val age = LastSyncAge.Never

    private fun status(
        pending: Int = 0,
        dead: Int = 0,
        parked: Int = 0,
        online: Boolean = true,
        at: Long? = null,
    ) = SyncStatus(pending, dead, parked, at, online)

    private fun section(status: SyncStatus) = SyncSectionState.of(status, now)

    @Test
    fun nothingWaitingMeansEverythingIsSent() {
        assertEquals(SyncSectionState.Synced(age), section(status()))
    }

    @Test
    fun pendingOpsWhileOnlineAreOfferedForSending() {
        assertEquals(SyncSectionState.Pending(3, age), section(status(pending = 3)))
    }

    @Test
    fun offlineDominatesAndCountsEverythingNotSent() {
        assertEquals(
            SyncSectionState.Offline(6, age),
            section(status(pending = 3, dead = 2, parked = 1, online = false)),
        )
        assertEquals(SyncSectionState.Offline(0, age), section(status(online = false)))
    }

    @Test
    fun opsRefusedForGoodAreFailedAndTheParkedOnesAreCountedApart() {
        assertEquals(SyncSectionState.Failed(2, 1, age), section(status(dead = 2, parked = 1)))
        assertEquals(SyncSectionState.Failed(2, 0, age), section(status(pending = 5, dead = 2)))
    }

    @Test
    fun onlyParkedOpsAreRejectedAndNotRetryable() {
        assertEquals(SyncSectionState.Rejected(2, age), section(status(pending = 1, parked = 2)))
    }

    @Test
    fun unsyncedIsEverythingNotOnTheServer() {
        assertEquals(6, status(pending = 3, dead = 2, parked = 1).unsynced)
    }

    @Test
    fun lastSyncAgeIsTyped() {
        val minute = 60_000L
        assertEquals(LastSyncAge.Never, LastSyncAge.of(null, now))
        assertEquals(LastSyncAge.JustNow, LastSyncAge.of(now - 59_000, now))
        assertEquals(LastSyncAge.JustNow, LastSyncAge.of(now + minute, now))
        assertEquals(LastSyncAge.Minutes(5), LastSyncAge.of(now - 5 * minute, now))
        assertEquals(LastSyncAge.Hours(3), LastSyncAge.of(now - 3 * 60 * minute - 10, now))
        assertEquals(LastSyncAge.Days(2), LastSyncAge.of(now - 49 * 60 * minute, now))
    }
}

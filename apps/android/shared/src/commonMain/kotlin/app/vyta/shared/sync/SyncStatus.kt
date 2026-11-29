package app.vyta.shared.sync

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Connectivity as the UI needs it: a hint, never a gate (writes are local-first). Platform implementation. */
interface NetworkMonitor {
    val isOnline: StateFlow<Boolean>
}

/**
 * What the sync indicator shows. [pending] ops wait for the next run; [failed] ops are dead or parked and need
 * [RetryUnsynced]; [lastSuccessAt] is epoch millis of the last good run, null if none yet.
 */
data class SyncStatus(
    val pending: Int,
    val failed: Int,
    val lastSuccessAt: Long?,
    val online: Boolean,
)

class ObserveSyncStatus(
    private val database: VytaDatabase,
    private val network: NetworkMonitor,
    private val dispatcher: CoroutineDispatcher,
) {
    operator fun invoke(): Flow<SyncStatus> {
        val pending =
            database.outboxQueries
                .countPending()
                .asFlow()
                .mapToOne(dispatcher)
        val failed =
            database.outboxQueries
                .countDeadOrParked()
                .asFlow()
                .mapToOne(dispatcher)
        val lastSuccess =
            database.syncStateQueries
                .selectState(SyncStateStore.LAST_SUCCESS_AT)
                .asFlow()
                .mapToOneOrNull(dispatcher)
                .map { it?.toLongOrNull() }
        return combine(pending, failed, lastSuccess, network.isOnline) { p, f, at, online ->
            SyncStatus(p.toInt(), f.toInt(), at, online)
        }.distinctUntilChanged()
    }
}

/** "Retry" action: puts every dead or parked op back to pending and asks for a sync. */
class RetryUnsynced(
    private val requeue: RequeueDeadOps,
    private val scheduler: SyncScheduler,
) {
    suspend operator fun invoke() {
        requeue(null)
        scheduler.requestSync()
    }
}

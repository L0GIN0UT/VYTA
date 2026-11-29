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
 * What the sync indicator shows. [pending] ops wait for the next run. [dead] ops were refused for good and are put
 * back by [RetryUnsynced]. [parked] ops were not understood by the server (an unknown entity) and wait for a newer
 * app version, which requeues them by itself: retrying cannot help them, so the UI must not offer it for them.
 * [lastSuccessAt] is epoch millis of the last good run, null if none yet.
 */
data class SyncStatus(
    val pending: Int,
    val dead: Int,
    val parked: Int,
    val lastSuccessAt: Long?,
    val online: Boolean,
)

class ObserveSyncStatus(
    private val database: VytaDatabase,
    private val network: NetworkMonitor,
    private val dispatcher: CoroutineDispatcher,
) {
    operator fun invoke(): Flow<SyncStatus> {
        val outbox = database.outboxQueries
        val pending = outbox.countPending().asFlow().mapToOne(dispatcher)
        val dead = outbox.countDead().asFlow().mapToOne(dispatcher)
        val parked = outbox.countParked().asFlow().mapToOne(dispatcher)
        val lastSuccess =
            database.syncStateQueries
                .selectState(SyncStateStore.LAST_SUCCESS_AT)
                .asFlow()
                .mapToOneOrNull(dispatcher)
                .map { it?.toLongOrNull() }
        return combine(pending, dead, parked, lastSuccess, network.isOnline) { p, d, k, at, online ->
            SyncStatus(p.toInt(), d.toInt(), k.toInt(), at, online)
        }.distinctUntilChanged()
    }
}

/** "Retry" action: puts the dead ops back to pending and asks for a sync; parked ops are left for the upgrade. */
class RetryUnsynced(
    private val requeue: RequeueDeadOps,
    private val scheduler: SyncScheduler,
) {
    suspend operator fun invoke() {
        requeue.onlyDead()
        scheduler.requestSync()
    }
}

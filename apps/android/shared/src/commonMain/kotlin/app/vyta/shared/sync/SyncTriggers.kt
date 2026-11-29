package app.vyta.shared.sync

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Requests a sync shortly after local writes: every change of the outbox restarts a debounce window, so a
 * burst of writes results in one request.
 */
class OutboxSyncTrigger(
    private val database: VytaDatabase,
    private val scheduler: SyncScheduler,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
) {
    private var job: Job? = null

    @OptIn(FlowPreview::class)
    fun start() {
        if (job?.isActive == true) return
        job =
            scope.launch {
                database.outboxQueries
                    .countPending()
                    .asFlow()
                    .mapToOne(dispatcher)
                    .distinctUntilChanged()
                    .debounce(debounceMillis)
                    .filter { it > 0 }
                    .collect { scheduler.requestSync() }
            }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DEBOUNCE_MILLIS = 3_000L
    }
}

/**
 * Ties background sync to the session: when a user is signed in the outbox trigger runs and the periodic
 * sync is scheduled; on logout both are stopped. The session must be restored before [start] so the initial
 * state is the real one (otherwise every app start would cancel the periodic work first).
 */
class SyncLifecycle(
    private val auth: AuthRepository,
    private val trigger: OutboxSyncTrigger,
    private val scheduler: SyncScheduler,
    private val scope: CoroutineScope,
) {
    fun start(): Job =
        scope.launch {
            auth.currentUser
                .map { it is SessionState.SignedIn }
                .distinctUntilChanged()
                .collect { signedIn ->
                    if (signedIn) {
                        trigger.start()
                        scheduler.schedulePeriodic()
                    } else {
                        trigger.stop()
                        scheduler.cancelAll()
                    }
                }
        }
}

/** Manual "sync now" for the UI; runs in the caller's scope and reports the outcome. */
class SyncNow(
    private val engine: SyncEngine,
) {
    suspend operator fun invoke(): SyncOutcome = engine.sync()
}

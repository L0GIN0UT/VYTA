package app.vyta.shared.sync

import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Puts dead or parked outbox ops back to `pending` with their attempts reset. Called automatically when the
 * app version changes and available for a future manual "retry" action.
 */
class RequeueDeadOps(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
) {
    /** [codes] limits the requeue to ops whose `last_error` is one of them; null requeues every dead/parked op. */
    suspend operator fun invoke(codes: Collection<String>? = null) {
        withContext(dispatcher) {
            when {
                codes == null -> database.outboxQueries.requeueAllDead()
                codes.isNotEmpty() -> database.outboxQueries.requeueDead(codes)
            }
        }
    }

    /** Manual retry: only ops that failed for good. Parked ops wait for an app version that knows their entity. */
    suspend fun onlyDead() {
        withContext(dispatcher) { database.outboxQueries.requeueOnlyDead() }
    }

    companion object {
        /** Reasons an upgraded app may be able to fix: the server did not know the entity or refused the body. */
        val ON_UPGRADE_CODES = setOf(PushStatus.UNKNOWN_ENTITY, "server_400", "server_413", "server_422")
    }
}

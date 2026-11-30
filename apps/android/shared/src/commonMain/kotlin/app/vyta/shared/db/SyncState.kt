package app.vyta.shared.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Key/value bookkeeping of the sync engine (pull cursor, ...). Cleared on account switch by [LocalDataGuard]. */
interface SyncStateStore {
    suspend fun get(key: String): String?

    suspend fun set(key: String, value: String)

    suspend fun remove(key: String)

    /** Emits the value now and on every change; null while the key is absent. */
    fun observe(key: String): Flow<String?>

    companion object {
        const val PULL_CURSOR = "pull_cursor"

        /** App version that last ran a sync; a change requeues parked ops. */
        const val APP_VERSION = "app_version"

        /** Set when a pull skipped a row it could not decode or validate; cleared by the re-pull after an upgrade. */
        const val PULL_SKIPPED = "pull_skipped"

        /** Epoch millis before which the server asked us not to sync again (Retry-After). */
        const val NOT_BEFORE = "not_before"

        /** Present once a pull from the start of the server history has reached its end (see MealSlotEditGate). */
        const val INITIAL_PULL_COMPLETE = "initial_pull_complete"

        /** Epoch millis at which the last fully successful sync run finished (shown in the profile). */
        const val LAST_SUCCESS_AT = "last_success_at"

        /**
         * Present while the last sync run failed (cleared by the next success); the value is the error class name
         * only. Lets the "restoring data" screen offer to continue without sync.
         */
        const val LAST_FAILURE = "last_failure"

        /** Set when the upgrade that made the profile and plans synced could not queue them; the engine retries. */
        const val PROFILE_BACKFILL_PENDING = "profile_backfill_pending"
    }
}

class SqlDelightSyncStateStore(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
) : SyncStateStore {
    override suspend fun get(key: String): String? =
        withContext(dispatcher) { database.syncStateQueries.selectState(key).executeAsOneOrNull() }

    override suspend fun set(key: String, value: String) {
        withContext(dispatcher) { database.syncStateQueries.upsertState(key, value) }
    }

    override suspend fun remove(key: String) {
        withContext(dispatcher) { database.syncStateQueries.deleteState(key) }
    }

    override fun observe(key: String): Flow<String?> =
        database.syncStateQueries
            .selectState(key)
            .asFlow()
            .mapToOneOrNull(dispatcher)
}

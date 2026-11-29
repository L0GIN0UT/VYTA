package app.vyta.shared.db

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Key/value bookkeeping of the sync engine (pull cursor, ...). Cleared on account switch by [LocalDataGuard]. */
interface SyncStateStore {
    suspend fun get(key: String): String?

    suspend fun set(key: String, value: String)

    companion object {
        const val PULL_CURSOR = "pull_cursor"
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
}

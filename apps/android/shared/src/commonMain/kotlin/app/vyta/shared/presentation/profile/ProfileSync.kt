package app.vyta.shared.presentation.profile

import app.vyta.shared.sync.ObserveSyncStatus
import app.vyta.shared.sync.RetryUnsynced
import app.vyta.shared.sync.SyncNow
import app.vyta.shared.sync.SyncOutcome
import app.vyta.shared.sync.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/** Result of putting the refused changes back in the queue. */
enum class RetryResult { DONE, FAILED }

/** What the profile needs from the sync layer; an interface so ViewModel tests use a scripted fake. */
interface ProfileSync {
    fun status(): Flow<SyncStatus>

    suspend fun syncNow(): SyncOutcome

    /** Puts the ops that failed for good back in the queue and asks for a sync. */
    suspend fun retryFailed(): RetryResult
}

class DefaultProfileSync(
    private val observe: ObserveSyncStatus,
    private val now: SyncNow,
    private val retry: RetryUnsynced,
) : ProfileSync {
    override fun status(): Flow<SyncStatus> = observe()

    override suspend fun syncNow(): SyncOutcome = now()

    @Suppress("TooGenericExceptionCaught")
    override suspend fun retryFailed(): RetryResult =
        try {
            retry()
            RetryResult.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            // A failed local write; the screen tells the user and the ops stay as they were.
            RetryResult.FAILED
        }
}

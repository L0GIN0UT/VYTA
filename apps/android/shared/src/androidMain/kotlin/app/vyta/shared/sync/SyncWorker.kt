package app.vyta.shared.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Runs one [SyncEngine] pass; what the outcome means for WorkManager is decided by [toWorkDecision]. */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params),
    KoinComponent {
    private val engine: SyncEngine by inject()
    private val scheduler: SyncScheduler by inject()

    override suspend fun doWork(): Result = engine.sync().let { outcome -> decide(outcome) }

    private suspend fun decide(outcome: SyncOutcome): Result =
        when (val decision = outcome.toWorkDecision()) {
            SyncWorkDecision.Done -> {
                // Writes that arrived while this run was busy would otherwise wait for the next trigger.
                if (outcome is SyncOutcome.Success && engine.hasPendingOps()) scheduler.requestSync()
                Result.success()
            }

            SyncWorkDecision.Continue -> {
                scheduler.requestSync()
                Result.success()
            }

            is SyncWorkDecision.RetryAfter -> {
                scheduler.requestSyncAfter(decision.seconds)
                Result.success()
            }

            SyncWorkDecision.Retry -> {
                Result.retry()
            }
        }
}

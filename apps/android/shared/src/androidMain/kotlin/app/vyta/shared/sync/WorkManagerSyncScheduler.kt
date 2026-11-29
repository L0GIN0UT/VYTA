package app.vyta.shared.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WorkManagerSyncScheduler(
    context: Context,
    private val logger: SyncLogger,
) : SyncScheduler {
    private val appContext = context.applicationContext
    private val workManager by lazy { WorkManager.getInstance(appContext) }
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    // WorkManager state is read synchronously, so every operation (enqueue, periodic, cancel) runs on this one
    // named background thread: never on the caller thread, and in call order, so a cancelAll after a
    // requestSync cannot be overtaken by it.
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "vyta-sync-scheduler") }

    override fun requestSync() = enqueueNow(delaySeconds = 0L)

    override fun requestSyncAfter(delaySeconds: Long) = enqueueNow(delaySeconds)

    /**
     * APPEND_OR_REPLACE (never REPLACE) keeps a running sync alive and queues the request behind it. If a
     * request is already waiting (ENQUEUED or BLOCKED behind a running one) another one adds nothing, so a
     * burst of writes can never grow the chain.
     */
    private fun enqueueNow(delaySeconds: Long) {
        executor.execute {
            runCatching {
                val waiting =
                    workManager
                        .getWorkInfosForUniqueWork(SyncWorkSpec.NOW_NAME)
                        .get()
                        .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
                if (!waiting) {
                    val request =
                        OneTimeWorkRequestBuilder<SyncWorker>()
                            .setConstraints(constraints)
                            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                            .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                SyncWorkSpec.BACKOFF_SECONDS,
                                TimeUnit.SECONDS,
                            ).build()
                    workManager.enqueueUniqueWork(SyncWorkSpec.NOW_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
                }
            }.onFailure { logger.warn("could not schedule sync: ${it::class.simpleName}") }
        }
    }

    override fun schedulePeriodic() =
        submit("schedule periodic") {
            val request =
                PeriodicWorkRequestBuilder<SyncWorker>(SyncWorkSpec.PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SyncWorkSpec.BACKOFF_SECONDS, TimeUnit.SECONDS)
                    .build()
            workManager.enqueueUniquePeriodicWork(SyncWorkSpec.PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

    override fun cancelAll() =
        submit("cancel") {
            workManager.cancelUniqueWork(SyncWorkSpec.PERIODIC_NAME)
            workManager.cancelUniqueWork(SyncWorkSpec.NOW_NAME)
        }

    // An exception escaping an executor task would reach the thread's uncaught handler and kill the app.
    private fun submit(what: String, op: () -> Unit) {
        executor.execute {
            runCatching(op).onFailure { logger.warn("could not $what sync: ${it::class.simpleName}") }
        }
    }
}

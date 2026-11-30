package app.vyta.shared.sync

import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.SyncStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class SkipReason {
    NOT_SIGNED_IN,

    /** A login or logout cancelled the run. */
    ACCOUNT_CHANGED,

    /** The local data belongs to another account (or to nobody yet); pushing would mix accounts. */
    OWNER_MISMATCH,
}

sealed interface SyncOutcome {
    /** [more] is true when a per-run cap was hit and another run should continue. */
    data class Success(
        val pushed: Int,
        val rejected: Int,
        val pulled: Int,
        val more: Boolean,
    ) : SyncOutcome

    data class Skipped(
        val reason: SkipReason,
    ) : SyncOutcome

    data class Failed(
        val error: SyncError,
    ) : SyncOutcome
}

/**
 * Serialises sync runs with account changes. A login or logout calls [exclusive], which CANCELS a running sync
 * (it must not outlive the session it belongs to, and a stalled network call must not delay the user) and
 * runs its block once the sync has stopped. A separate object so the auth layer can use it without depending
 * on the engine.
 */
class SyncLock {
    private val mutex = Mutex()
    private val running = MutableStateFlow<Job?>(null)

    /** Runs [block] as the one active sync; null if an account change cancelled it. */
    suspend fun <T : Any> runCancellable(block: suspend () -> T): T? =
        mutex.withLock {
            coroutineScope {
                val job = async { block() }
                running.value = job
                try {
                    job.await()
                } catch (e: CancellationException) {
                    // Only the sync was cancelled (by exclusive); a cancelled caller must still propagate.
                    if (currentCoroutineContext().isActive) null else throw e
                } finally {
                    running.value = null
                }
            }
        }

    /** Cancels a running sync, waits until it has stopped, then runs [block] with no sync active. */
    suspend fun <T> exclusive(block: suspend () -> T): T {
        running.value?.cancel()
        return mutex.withLock { block() }
    }
}

/**
 * One sync run: push the outbox, then pull until the server history is exhausted. Runs are serialised by
 * [lock] (a second caller waits and then does its own, usually trivial, run). Does nothing, and makes no
 * HTTP call, unless a user is signed in and owns the local data.
 */
@Suppress("LongParameterList", "TooManyFunctions") // constructor injection; one cohesive run
class SyncEngine(
    private val auth: AuthRepository,
    private val guard: LocalDataGuard,
    private val api: SyncApi,
    private val pusher: OutboxPusher,
    private val applier: PullApplier,
    private val state: SyncStateStore,
    private val logger: SyncLogger,
    private val clock: AppClock,
    private val lock: SyncLock,
    private val requeue: RequeueDeadOps,
    private val appVersion: String,
    private val pullLimit: Int = PULL_LIMIT,
    private val maxPullPages: Int = MAX_PULL_PAGES_PER_RUN,
    /** Re-runs the idempotent profile/plan backfill after the 4 -> 5 upgrade (PROFILE_BACKFILL_PENDING). */
    private val profileBackfill: suspend () -> Unit = {},
    /** Called (without the sync lock) after a run that applied server changes; must not block. */
    private val afterPull: () -> Unit = {},
) {
    suspend fun sync(): SyncOutcome {
        val outcome = syncLocked()
        if (outcome is SyncOutcome.Success && outcome.pulled > 0) afterPull()
        return outcome
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun syncLocked(): SyncOutcome =
        lock.runCancellable {
            try {
                run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A local database failure must not crash the worker; only the class name is logged.
                logger.warn("sync aborted by a local failure: ${e::class.simpleName}")
                val error = SyncError.Storage(e::class.simpleName.orEmpty())
                recordFailureSafely(error)
                SyncOutcome.Failed(error)
            }
        } ?: SyncOutcome.Skipped(SkipReason.ACCOUNT_CHANGED)

    /** True while writes wait in the outbox; the worker uses it to chain a follow-up run. */
    suspend fun hasPendingOps(): Boolean = pusher.hasPending()

    private fun currentUserId(): String? = (auth.currentUser.value as? SessionState.SignedIn)?.user?.id

    private suspend fun run(): SyncOutcome {
        // A worker may start before the stored session was read; without this it would see "signed out".
        withTimeoutOrNull(RESTORE_WAIT_MILLIS) { auth.awaitRestored() }
        val userId = currentUserId()
        val waitSeconds = secondsUntilNotBefore()
        return when {
            userId == null -> {
                SyncOutcome.Skipped(SkipReason.NOT_SIGNED_IN)
            }

            !guard.canSync(userId) -> {
                SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH)
            }

            waitSeconds != null -> {
                // Not through remember(): that would extend the pause that is already running.
                val error = SyncError.RateLimited(waitSeconds)
                markFailure(error)
                SyncOutcome.Failed(error)
            }

            else -> {
                requeueAfterUpgrade()
                retryProfileBackfill()
                remember(pushThenPull(userId))
            }
        }
    }

    /** Remaining seconds of a server-requested pause (Retry-After), or null when sync may run. */
    private suspend fun secondsUntilNotBefore(): Long? {
        val until = state.get(SyncStateStore.NOT_BEFORE)?.toLongOrNull() ?: return null
        val remainingMillis = until - clock.nowMillis()
        return if (remainingMillis > 0) (remainingMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND else null
    }

    /** Stores a Retry-After as a not-before time so every trigger, not just this run, respects it. */
    private suspend fun remember(outcome: SyncOutcome): SyncOutcome {
        val seconds = (outcome as? SyncOutcome.Failed)?.error?.retryAfterSeconds()
        if (seconds != null) {
            val pause = seconds.coerceIn(MIN_RETRY_AFTER_SECONDS, MAX_RETRY_AFTER_SECONDS)
            state.set(SyncStateStore.NOT_BEFORE, (clock.nowMillis() + pause * MILLIS_PER_SECOND).toString())
        }
        if (outcome is SyncOutcome.Success) {
            state.remove(SyncStateStore.NOT_BEFORE)
            state.remove(SyncStateStore.LAST_FAILURE)
            state.set(SyncStateStore.LAST_SUCCESS_AT, clock.nowMillis().toString())
        } else if (outcome is SyncOutcome.Failed) {
            markFailure(outcome.error)
        }
        return outcome
    }

    /** The failure record of a run that already failed must not turn that failure into a crash. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun recordFailureSafely(error: SyncError) {
        try {
            markFailure(error)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("could not record the sync failure: ${e::class.simpleName}")
        }
    }

    /**
     * The upgrade backfill that queues the profile and plans failed once (marker set): repeat it until it works,
     * so the data of a user who upgraded still reaches the server. A failure is logged and never stops the run.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun retryProfileBackfill() {
        if (state.get(SyncStateStore.PROFILE_BACKFILL_PENDING) == null) return
        try {
            profileBackfill()
            state.remove(SyncStateStore.PROFILE_BACKFILL_PENDING)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            logger.warn("profile backfill retry failed: ${e::class.simpleName}")
        }
    }

    private suspend fun markFailure(error: SyncError) {
        state.set(SyncStateStore.LAST_FAILURE, error::class.simpleName.orEmpty().ifEmpty { "unknown" })
    }

    private fun SyncError.retryAfterSeconds(): Long? =
        when (this) {
            is SyncError.RateLimited -> retryAfterSeconds
            is SyncError.Server -> retryAfterSeconds
            else -> null
        }

    /**
     * A new app version may know entities or rules the old one did not: give parked/dead ops another try, and pull
     * everything again when the old version skipped rows. Idempotent, and public so the bootstrap can run it before
     * routing subscribes: a user without a plan then waits in "restoring data" instead of seeing onboarding flash.
     */
    suspend fun requeueAfterUpgrade() {
        val stored = state.get(SyncStateStore.APP_VERSION)
        if (stored != appVersion) {
            if (stored != null) {
                requeue(RequeueDeadOps.ON_UPGRADE_CODES)
                if (state.get(SyncStateStore.PULL_SKIPPED) != null) {
                    // Rows skipped by the old version may be understood now: pull everything again (idempotent).
                    state.remove(SyncStateStore.PULL_CURSOR)
                    state.remove(SyncStateStore.PULL_SKIPPED)
                    // Until that full pull ends, "no plan" may only mean "not pulled yet": routing waits for it.
                    state.remove(SyncStateStore.INITIAL_PULL_COMPLETE)
                }
            }
            state.set(SyncStateStore.APP_VERSION, appVersion)
        }
    }

    private suspend fun pushThenPull(userId: String): SyncOutcome {
        val stillSignedIn: suspend () -> Boolean = { currentUserId() == userId && guard.canSync(userId) }
        return when (val pushed = pusher.pushAll(userId, stillSignedIn)) {
            is SyncResult.Failure -> {
                if (pushed.error == SyncError.OwnerChanged) {
                    SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH)
                } else {
                    SyncOutcome.Failed(pushed.error)
                }
            }

            is SyncResult.Success -> {
                pull(userId, pushed.value)
            }
        }
    }

    @Suppress("ReturnCount") // a small state machine: every exit is an outcome
    private suspend fun pull(userId: String, push: PushStats): SyncOutcome {
        var pulled = 0
        var pages = 0
        var restarted = false
        while (true) {
            when (val response = api.pull(state.get(SyncStateStore.PULL_CURSOR), pullLimit)) {
                is SyncResult.Failure -> {
                    if (!response.error.isCursorProblem() || restarted) return SyncOutcome.Failed(response.error)
                    restarted = true
                    state.remove(SyncStateStore.PULL_CURSOR)
                    state.remove(SyncStateStore.INITIAL_PULL_COMPLETE)
                }

                is SyncResult.Success -> {
                    val page = response.value
                    when (val applied = applier.apply(userId, page)) {
                        PageResult.OwnerMismatch -> return SyncOutcome.Skipped(SkipReason.OWNER_MISMATCH)
                        is PageResult.Applied -> pulled += applied.applied
                    }
                    pages++
                    if (!page.hasMore) {
                        state.set(SyncStateStore.INITIAL_PULL_COMPLETE, "1")
                        return SyncOutcome.Success(push.pushed, push.rejected, pulled, more = push.remaining)
                    }
                    if (pages >= maxPullPages) {
                        return SyncOutcome.Success(push.pushed, push.rejected, pulled, more = true)
                    }
                }
            }
        }
    }

    private fun SyncError.isCursorProblem() = this == SyncError.CursorReset || this == SyncError.InvalidCursor

    companion object {
        const val PULL_LIMIT = 200
        const val MAX_PULL_PAGES_PER_RUN = 50
        const val RESTORE_WAIT_MILLIS = 10_000L
        private const val MILLIS_PER_SECOND = 1000L
    }
}

/** What a background worker should do with the result of a run. */
sealed interface SyncWorkDecision {
    /** Done; the worker checks for writes that arrived meanwhile. */
    data object Done : SyncWorkDecision

    /** More data or ops are waiting; run again right away. */
    data object Continue : SyncWorkDecision

    /** Transient failure: retry with backoff. */
    data object Retry : SyncWorkDecision

    /** The server asked to wait: finish now and schedule the next run after [seconds]. */
    data class RetryAfter(
        val seconds: Long,
    ) : SyncWorkDecision
}

/** Floor for a server-requested delay, so a tiny or zero `Retry-After` cannot cause a tight loop. */
const val MIN_RETRY_AFTER_SECONDS = 30L

/** Ceiling, so a bogus header cannot park sync for days. */
const val MAX_RETRY_AFTER_SECONDS = 6 * 60 * 60L

fun SyncOutcome.toWorkDecision(): SyncWorkDecision =
    when (this) {
        is SyncOutcome.Success -> if (more) SyncWorkDecision.Continue else SyncWorkDecision.Done
        is SyncOutcome.Skipped -> SyncWorkDecision.Done
        is SyncOutcome.Failed -> error.toWorkDecision()
    }

private fun retryAfter(seconds: Long?): SyncWorkDecision =
    if (seconds == null) {
        SyncWorkDecision.Retry
    } else {
        SyncWorkDecision.RetryAfter(seconds.coerceIn(MIN_RETRY_AFTER_SECONDS, MAX_RETRY_AFTER_SECONDS))
    }

/** Every failure is retried: a permanent failure result would also fail the work chained behind it. */
private fun SyncError.toWorkDecision(): SyncWorkDecision =
    when (this) {
        SyncError.Unauthorized, SyncError.OwnerChanged -> SyncWorkDecision.Done
        is SyncError.RateLimited -> SyncWorkDecision.RetryAfter(retryAfterSeconds.orMin())
        is SyncError.Server -> retryAfter(retryAfterSeconds)
        SyncError.Network, SyncError.CursorReset, SyncError.InvalidCursor -> SyncWorkDecision.Retry
        is SyncError.BodyRejected -> SyncWorkDecision.Retry
        is SyncError.Protocol, is SyncError.Storage -> SyncWorkDecision.Retry
    }

private fun Long?.orMin(): Long = (this ?: 0L).coerceIn(MIN_RETRY_AFTER_SECONDS, MAX_RETRY_AFTER_SECONDS)

package app.vyta.shared.catalog

import app.vyta.shared.common.AppClock
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Retries the codes scanned while the catalog was unreachable. A found product is cached silently (the user is not
 * interrupted); a code that stays unreachable is backed off, and one that is unknown is simply dropped.
 */
class ResolvePendingLookups(
    private val pending: PendingLookupStore,
    private val lookup: LookupBarcode,
    private val catalog: CatalogRepository,
) {
    /**
     * How many codes were settled and whether the whole queue must rest. The run stops at the first sign that the
     * server (or the network, or the session) cannot be asked now: the next codes would meet the same answer.
     */
    data class Outcome(
        val settled: Int,
        /** How long no request should be made (the server's `Retry-After`, or a base delay); null: no need to rest. */
        val pauseMillis: Long?,
    )

    suspend operator fun invoke(): Outcome {
        pending.expire()
        var settled = 0
        for (row in pending.due(BATCH)) {
            val step = step(row)
            if (step.settled) settled++
            if (step.stop) return Outcome(settled, step.pauseMillis)
        }
        return Outcome(settled, null)
    }

    private class Step(
        val settled: Boolean = false,
        val stop: Boolean = false,
        val pauseMillis: Long? = null,
    )

    private suspend fun step(row: PendingLookup): Step {
        // The food may have arrived by sync meanwhile (an own food the catalog reported as owned).
        if (catalog.ownByGtin14(row.gtin14) != null) {
            pending.resolved(row.gtin14)
            return Step(settled = true)
        }
        return when (val remote = lookup.fetchRemote(row.gtin14)) {
            is RemoteLookup.Retry -> {
                val wait = remote.retryAfterSeconds.secondsToMillis()
                pending.failed(row.gtin14, wait)
                // Server trouble or no network: the next codes would fail the same way, and each costs an attempt.
                Step(stop = true, pauseMillis = wait ?: if (remote.offline) OFFLINE_REST_MILLIS else BASE_REST_MILLIS)
            }

            RemoteLookup.OwnFoodNotSynced -> {
                // The pull was asked for. The normal backoff (and the attempt limit) applies, so a food that never
                // arrives cannot make the queue ask the catalog every minute for a week.
                pending.failed(row.gtin14, null)
                Step()
            }

            RemoteLookup.SessionNotReady -> {
                // The token was refused: keep the code (no attempt counted) and rest.
                pending.postpone(row.gtin14, BASE_REST_MILLIS)
                Step(stop = true, pauseMillis = BASE_REST_MILLIS)
            }

            is RemoteLookup.Done -> {
                val result = remote.result
                if (result is BarcodeLookup.RateLimited) {
                    val wait = result.retryAfterSeconds.secondsToMillis()
                    pending.failed(row.gtin14, wait)
                    Step(stop = true, pauseMillis = wait ?: BASE_REST_MILLIS)
                } else {
                    pending.resolved(row.gtin14)
                    Step(settled = true)
                }
            }
        }
    }

    private companion object {
        const val BATCH = PendingLookupPolicy.MAX_ROWS
        const val BASE_REST_MILLIS = PendingLookupPolicy.BASE_DELAY_MILLIS
        const val OFFLINE_REST_MILLIS = 15_000L
    }
}

/**
 * Fetches catalog foods that diary entries and recipes reference but the phone does not have (a second device, or a
 * restore), 100 ids per request. A food the server does not return stays missing: that is never read as a deletion,
 * and it is not asked for again for [MISSING_BACKOFF_MILLIS], so one id that never comes does not hold up the others.
 */
class HydrateCatalogFoods(
    private val catalog: CatalogRepository,
    private val api: CatalogApi,
    private val clock: AppClock,
    private val guard: LocalDataGuard,
) {
    /** Returns how many foods were cached. Stops on the first failed request; the next run continues. */
    suspend operator fun invoke(): Int {
        var cached = 0
        val owner = guard.ownerUserId()
        for (chunk in catalog.missingReferencedFoodIds(MAX_PER_RUN).chunked(CHUNK)) {
            when (val response = api.byIds(chunk)) {
                is CatalogResult.Success -> {
                    val stored =
                        response.value.foods.mapNotNull {
                            catalog.cache(
                                it,
                                etag = null,
                                ownerAtStart = owner,
                            )
                        }
                    cached += stored.size
                    val stillMissing = chunk - stored.map { it.id }.toSet()
                    catalog.markMissing(stillMissing, clock.nowMillis() + MISSING_BACKOFF_MILLIS)
                }

                is CatalogResult.Failure -> {
                    return cached
                }
            }
        }
        return cached
    }

    companion object {
        const val CHUNK = 100
        const val MAX_PER_RUN = 1_000
        const val MISSING_BACKOFF_MILLIS = 6L * 60 * 60 * 1000
    }
}

/** Drops cached foods nothing uses that were cached more than [MAX_AGE_MILLIS] ago. */
class PruneCatalogCache(
    private val catalog: CatalogRepository,
    private val clock: AppClock,
) {
    suspend operator fun invoke(): Long = catalog.prune(clock.nowMillis() - MAX_AGE_MILLIS)

    companion object {
        const val MAX_AGE_MILLIS = 90L * 24 * 60 * 60 * 1000
    }
}

/**
 * Runs the catalog maintenance at the right moments: on start (prune), and while the phone is online and signed in
 * (retry deferred lookups when they are due, hydrate); after a sync pull (hydrate). A deferred code is due at once, so
 * it is tried when the network returns; after a failed try the loop sleeps until the earliest backoff ends. Each run is
 * serialized and one failing run never stops the next. On sign-out the loop stops and what was remembered is dropped.
 */
@Suppress("LongParameterList") // constructor-injected collaborators
class CatalogBackground(
    private val resolve: ResolvePendingLookups,
    private val hydrate: HydrateCatalogFoods,
    private val prune: PruneCatalogCache,
    private val pending: PendingLookupStore,
    private val clock: AppClock,
    private val logger: SyncLogger,
    private val scope: CoroutineScope,
    /** Called on sign-out: forget answers kept in memory (lookup memo, search results). */
    private val onSignedOut: suspend () -> Unit = {},
) {
    private val lock = Mutex()
    private val nudges = MutableStateFlow(0)

    /** No request to the catalog before this time (epoch ms): one pause for the whole queue, not one per code. */
    private var pausedUntil = 0L

    /** Looks at the queue soon (a code was just stored for later). */
    fun nudge() {
        nudges.update { it + 1 }
    }

    fun start(online: Flow<Boolean>, signedIn: Flow<Boolean>): Job =
        scope.launch {
            launch { runSafely { prune() } }
            launch {
                signedIn.distinctUntilChanged().filter { !it }.collect {
                    // The next account must not inherit this one's pause.
                    pausedUntil = 0L
                    onSignedOut()
                }
            }
            combine(
                online.distinctUntilChanged(),
                signedIn.distinctUntilChanged(),
                nudges,
            ) { on, auth, _ -> on && auth }
                .collectLatest { active -> if (active) loopWhileActive() }
        }

    /** Call after a sync pull applied changes: the diary may now reference foods the phone does not have. */
    fun afterPull(): Job = scope.launch { runSafely { hydrate() } }

    private suspend fun loopWhileActive() {
        while (true) {
            if (clock.nowMillis() >= pausedUntil) {
                runSafely {
                    val outcome = resolve()
                    outcome.pauseMillis?.let { pausedUntil = maxOf(pausedUntil, clock.nowMillis() + it) }
                    // While the catalog is resting, the other requests rest with it.
                    if (outcome.pauseMillis == null) hydrate()
                }
            }
            val next = nextDueOrSoon() ?: return
            delay((maxOf(next, pausedUntil) - clock.nowMillis()).coerceAtLeast(MIN_LOOP_DELAY_MILLIS))
        }
    }

    /** When the queue should be looked at next; a failing read only means "soon", it never ends the loop. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun nextDueOrSoon(): Long? =
        try {
            pending.nextDueAt()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("catalog queue read failed: ${e::class.simpleName}")
            clock.nowMillis() + QUEUE_READ_RETRY_MILLIS
        }

    @Suppress("TooGenericExceptionCaught") // one failing run must not stop the background work
    private suspend fun runSafely(block: suspend () -> Any?) {
        try {
            lock.withLock { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("catalog background run failed: ${e::class.simpleName}")
        }
    }

    private companion object {
        const val MIN_LOOP_DELAY_MILLIS = 1_000L
        const val QUEUE_READ_RETRY_MILLIS = 15_000L
    }
}

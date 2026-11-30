package app.vyta.shared.catalog

import app.vyta.shared.common.AppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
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
) {
    /** Returns how many codes were settled. Stops early when the server asks to slow down. */
    suspend operator fun invoke(): Int {
        pending.expire()
        var settled = 0
        for (row in pending.due(BATCH)) {
            when (val remote = lookup.fetchRemote(row.gtin14)) {
                is RemoteLookup.Retry -> {
                    pending.failed(row.gtin14, remote.retryAfterSeconds.secondsToMillis())
                }

                is RemoteLookup.Done -> {
                    val result = remote.result
                    if (result is BarcodeLookup.RateLimited) {
                        pending.failed(row.gtin14, result.retryAfterSeconds.secondsToMillis())
                        return settled
                    }
                    pending.resolved(row.gtin14)
                    settled++
                }
            }
        }
        return settled
    }

    private companion object {
        const val BATCH = PendingLookupPolicy.MAX_ROWS
    }
}

/**
 * Fetches catalog foods that diary entries and recipes reference but the phone does not have (a second device, or a
 * restore), 100 ids per request. A food the server does not return stays missing: that is never read as a deletion.
 */
class HydrateCatalogFoods(
    private val catalog: CatalogRepository,
    private val api: CatalogApi,
) {
    /** Returns how many foods were cached. Stops on the first failed request; the next run continues. */
    suspend operator fun invoke(): Int {
        var cached = 0
        for (chunk in catalog.missingReferencedFoodIds(MAX_PER_RUN).chunked(CHUNK)) {
            when (val response = api.byIds(chunk)) {
                is CatalogResult.Success -> {
                    response.value.foods.forEach { catalog.cache(it, etag = null) }
                    cached += response.value.foods.size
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
 * Runs the catalog maintenance at the right moments: on start (prune), whenever the phone comes online (retry deferred
 * lookups, hydrate), and after a sync pull (hydrate). Each run is serialized; failures only skip a run.
 */
class CatalogBackground(
    private val resolve: ResolvePendingLookups,
    private val hydrate: HydrateCatalogFoods,
    private val prune: PruneCatalogCache,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()

    fun start(online: Flow<Boolean>): Job =
        scope.launch {
            launch { runExclusive { prune() } }
            online.distinctUntilChanged().filter { it }.collect { runExclusive { resolveAndHydrate() } }
        }

    /** Call after a sync pull applied changes: the diary may now reference foods the phone does not have. */
    fun afterPull(): Job = scope.launch { runExclusive { hydrate() } }

    private suspend fun resolveAndHydrate() {
        resolve()
        hydrate()
    }

    private suspend fun runExclusive(block: suspend () -> Any?) {
        lock.withLock { block() }
    }
}

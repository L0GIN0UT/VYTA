package app.vyta.shared.catalog

import app.vyta.shared.common.AppClock
import app.vyta.shared.food.Food
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a found product came from. */
enum class FoundVia { OWN, CACHE, CATALOG }

/** Outcome of looking a scanned product code up. */
sealed interface BarcodeLookup {
    data class Found(
        val food: Food,
        val via: FoundVia,
    ) : BarcodeLookup

    /** A draft for the manual form; it is not a food, is never cached and cannot be logged. */
    data class NeedsReview(
        val draft: NeedsReviewDto,
    ) : BarcodeLookup

    data object NotFound : BarcodeLookup

    /** No network or the catalog is unavailable: the code was saved and is retried when possible. */
    data object Deferred : BarcodeLookup

    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : BarcodeLookup

    /** The request was refused or unreadable; nothing to retry automatically. */
    data object Failed : BarcodeLookup
}

/** Result of one request to the catalog for a code, before any deferral decision. */
internal sealed interface RemoteLookup {
    data class Done(
        val result: BarcodeLookup,
    ) : RemoteLookup

    /** Network or server trouble: worth retrying later ([retryAfterSeconds] from the server, if any). */
    data class Retry(
        val retryAfterSeconds: Long?,
    ) : RemoteLookup
}

private const val MEMO_MILLIS = 60_000L
private const val MILLIS_PER_SECOND = 1_000L

/**
 * Resolves a product code: the user's own food (works offline) -> cached catalog food (offline in well under a second,
 * revalidated in the background with the stored `ETag`) -> `GET /v1/foods/by-gtin`. A code that cannot be resolved for
 * lack of network or because the catalog is unavailable is stored as a pending lookup and retried later
 * ([ResolvePendingLookups]). Repeated scans of one code within a minute reuse the last remote answer.
 */
class LookupBarcode(
    private val catalog: CatalogRepository,
    private val api: CatalogApi,
    private val pending: PendingLookupStore,
    private val clock: AppClock,
    private val scope: CoroutineScope,
) {
    private val memoLock = Mutex()
    private val memo = mutableMapOf<String, Pair<Long, BarcodeLookup>>()

    suspend operator fun invoke(gtin14: String): BarcodeLookup = local(gtin14) ?: recall(gtin14) ?: remote(gtin14)

    private suspend fun local(gtin14: String): BarcodeLookup? {
        val own = catalog.ownByGtin14(gtin14)
        val cached = if (own == null) catalog.cachedByGtin14(gtin14) else null
        if (cached != null) scope.launch { revalidate(gtin14, cached) }
        return when {
            own != null -> BarcodeLookup.Found(own, FoundVia.OWN)
            cached != null -> BarcodeLookup.Found(cached, FoundVia.CACHE)
            else -> null
        }
    }

    private suspend fun remote(gtin14: String): BarcodeLookup =
        when (val remote = fetchRemote(gtin14)) {
            is RemoteLookup.Done -> {
                remember(gtin14, remote.result)
                remote.result
            }

            is RemoteLookup.Retry -> {
                pending.defer(gtin14)
                BarcodeLookup.Deferred
            }
        }

    /** One request to the catalog; a found food is cached. Used by the deferred-lookup retry as well. */
    internal suspend fun fetchRemote(gtin14: String): RemoteLookup =
        when (val response = api.byGtin(gtin14)) {
            is CatalogResult.Success -> RemoteLookup.Done(answer(response.value))
            is CatalogResult.Failure -> failure(response.error)
        }

    private suspend fun answer(answer: GtinAnswer): BarcodeLookup =
        when (answer) {
            is GtinAnswer.Found -> BarcodeLookup.Found(catalog.cache(answer.food, answer.etag), FoundVia.CATALOG)
            is GtinAnswer.NeedsReview -> BarcodeLookup.NeedsReview(answer.draft)
            GtinAnswer.NotFound, GtinAnswer.NotModified -> BarcodeLookup.NotFound
        }

    private fun failure(error: CatalogError): RemoteLookup =
        when (error) {
            CatalogError.Network -> {
                RemoteLookup.Retry(null)
            }

            is CatalogError.Unavailable -> {
                RemoteLookup.Retry(error.retryAfterSeconds)
            }

            is CatalogError.RateLimited -> {
                RemoteLookup.Done(BarcodeLookup.RateLimited(error.retryAfterSeconds))
            }

            CatalogError.Unauthorized, CatalogError.Rejected, is CatalogError.Protocol -> {
                RemoteLookup.Done(BarcodeLookup.Failed)
            }
        }

    private suspend fun revalidate(gtin14: String, cached: Food) {
        when (val response = api.byGtin(gtin14, cached.catalogEtag)) {
            is CatalogResult.Success -> {
                when (val answer = response.value) {
                    GtinAnswer.NotModified -> catalog.touch(cached.id)

                    is GtinAnswer.Found -> catalog.cache(answer.food, answer.etag)

                    // The cache stays: a food the user already logged must not vanish because the catalog changed.
                    GtinAnswer.NotFound, is GtinAnswer.NeedsReview -> Unit
                }
            }

            is CatalogResult.Failure -> {
                Unit
            }
        }
    }

    private suspend fun recall(gtin14: String): BarcodeLookup? =
        memoLock.withLock {
            val (at, result) = memo[gtin14] ?: return null
            result.takeIf { clock.nowMillis() - at < MEMO_MILLIS }
        }

    private suspend fun remember(gtin14: String, result: BarcodeLookup) {
        val reusable = result is BarcodeLookup.Found || result is BarcodeLookup.NotFound
        if (reusable) memoLock.withLock { memo[gtin14] = clock.nowMillis() to result }
    }
}

internal fun Long?.secondsToMillis(): Long? = this?.times(MILLIS_PER_SECOND)

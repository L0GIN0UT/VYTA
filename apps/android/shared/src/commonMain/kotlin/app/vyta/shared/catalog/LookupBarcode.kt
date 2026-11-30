package app.vyta.shared.catalog

import app.vyta.shared.barcode.GTIN14_LENGTH
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.food.Food
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a found product came from. */
enum class FoundVia { OWN, CACHE, CATALOG }

/** Why a code could not be resolved right away. */
enum class DeferReason {
    /** No network. */
    OFFLINE,

    /** There is a network but the catalog did not answer (unavailable): tried again in a minute or so. */
    RETRY_SOON,

    /** The code is the user's own food, which sync has not brought to this phone yet. */
    OWN_FOOD,
}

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

    /** The code was saved and is retried when possible; [reason] says why it could not be resolved now. */
    data class Deferred(
        val reason: DeferReason,
    ) : BarcodeLookup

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
        val offline: Boolean = false,
    ) : RemoteLookup

    /** The session is not usable right now (token refused): the code must be kept, never dropped. */
    data object SessionNotReady : RemoteLookup

    /** The code is the user's own food, which sync has not delivered yet: a pull was asked for. */
    data object OwnFoodNotSynced : RemoteLookup
}

private const val MEMO_MILLIS = 60_000L
private const val MAX_MEMO_ENTRIES = 100
private const val MILLIS_PER_SECOND = 1_000L

/** `Retry-After` is trusted up to six hours; a larger (or hostile) value would park a code for days. */
internal const val MAX_RETRY_AFTER_SECONDS = 6L * 60 * 60

internal fun Long?.secondsToMillis(): Long? = this?.coerceIn(0L, MAX_RETRY_AFTER_SECONDS)?.times(MILLIS_PER_SECOND)

/**
 * Resolves a product code: the user's own food (works offline) -> cached catalog food (offline in well under a second,
 * revalidated in the background with the stored `ETag`) -> `GET /v1/foods/by-gtin`. A code that cannot be resolved for
 * lack of network or because the catalog is unavailable is stored as a pending lookup and retried later
 * ([ResolvePendingLookups]). Repeated scans of one code within a minute reuse the last remote answer. Only a
 * 14-digit code is accepted: it ends up in a URL path and in the local database.
 */
@Suppress("LongParameterList", "TooManyFunctions") // collaborators; one small step per function
class LookupBarcode(
    private val catalog: CatalogRepository,
    private val api: CatalogApi,
    private val pending: PendingLookupStore,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    private val guard: LocalDataGuard,
    /** Called when a code was stored for later, so the background loop looks at it soon. */
    private val onDeferred: () -> Unit = {},
    /** Asks for a sync pull: the catalog reported a food as the user's own that is not on this phone yet. */
    private val requestPull: () -> Unit = {},
) {
    private val memoLock = Mutex()
    private val memo = LinkedHashMap<String, Pair<Long, BarcodeLookup>>()
    private val revalidations = mutableSetOf<Job>()

    suspend operator fun invoke(gtin14: String): BarcodeLookup =
        if (!isGtin14(gtin14)) {
            BarcodeLookup.Failed
        } else {
            val owner = guard.ownerUserId()
            local(gtin14) ?: recall(gtin14) ?: remote(gtin14, owner)
        }

    /** Forgets remembered answers and stops background checks (sign-out, another account). */
    suspend fun clear() {
        memoLock.withLock {
            memo.clear()
            revalidations.toList().forEach { it.cancel() }
            revalidations.clear()
        }
    }

    private suspend fun local(gtin14: String): BarcodeLookup? {
        val own = catalog.ownByGtin14(gtin14)
        val cached = if (own == null) catalog.cachedByGtin14(gtin14) else null
        if (cached != null) revalidateInBackground(gtin14, cached)
        return when {
            own != null -> BarcodeLookup.Found(own, FoundVia.OWN)
            cached != null -> BarcodeLookup.Found(cached, FoundVia.CACHE)
            else -> null
        }
    }

    private suspend fun remote(gtin14: String, owner: String?): BarcodeLookup =
        when (val remote = fetchRemote(gtin14)) {
            is RemoteLookup.Done -> {
                remember(gtin14, remote.result)
                remote.result
            }

            is RemoteLookup.Retry -> {
                val notBefore = remote.retryAfterSeconds.secondsToMillis()?.let { clock.nowMillis() + it } ?: 0L
                defer(gtin14, owner, notBefore, if (remote.offline) DeferReason.OFFLINE else DeferReason.RETRY_SOON)
            }

            RemoteLookup.OwnFoodNotSynced -> {
                defer(gtin14, owner, 0L, DeferReason.OWN_FOOD)
            }

            RemoteLookup.SessionNotReady -> {
                BarcodeLookup.Failed
            }
        }

    private suspend fun defer(
        gtin14: String,
        owner: String?,
        notBeforeMillis: Long,
        reason: DeferReason,
    ): BarcodeLookup {
        // A sign-out or account switch while the request was in flight: nothing is written for the old account.
        if (guard.ownerUserId() != owner) return BarcodeLookup.Failed
        pending.defer(gtin14, owner, notBeforeMillis)
        onDeferred()
        return BarcodeLookup.Deferred(reason)
    }

    /** One request to the catalog; a found food is cached. Used by the deferred-lookup retry as well. */
    internal suspend fun fetchRemote(gtin14: String): RemoteLookup {
        val owner = guard.ownerUserId()
        return when (val response = api.byGtin(gtin14)) {
            is CatalogResult.Success -> answer(response.value, owner)
            is CatalogResult.Failure -> failure(response.error)
        }
    }

    private suspend fun answer(answer: GtinAnswer, owner: String?): RemoteLookup =
        when (answer) {
            is GtinAnswer.Found -> {
                when {
                    // An own food is not cached (it arrives by sync): ask for a pull, keep the code, count no attempt.
                    answer.food.owned -> {
                        requestPull()
                        RemoteLookup.OwnFoodNotSynced
                    }

                    // A stale session's answer is dropped.
                    else -> {
                        catalog.cache(answer.food, answer.etag, owner)?.let {
                            RemoteLookup.Done(BarcodeLookup.Found(it, FoundVia.CATALOG))
                        } ?: RemoteLookup.Retry(null)
                    }
                }
            }

            is GtinAnswer.NeedsReview -> {
                RemoteLookup.Done(BarcodeLookup.NeedsReview(answer.draft))
            }

            GtinAnswer.NotFound, GtinAnswer.NotModified -> {
                RemoteLookup.Done(BarcodeLookup.NotFound)
            }
        }

    private fun failure(error: CatalogError): RemoteLookup =
        when (error) {
            CatalogError.Network -> RemoteLookup.Retry(null, offline = true)
            is CatalogError.Unavailable -> RemoteLookup.Retry(error.retryAfterSeconds)
            is CatalogError.RateLimited -> RemoteLookup.Done(BarcodeLookup.RateLimited(error.retryAfterSeconds))
            CatalogError.Unauthorized -> RemoteLookup.SessionNotReady
            CatalogError.Rejected, is CatalogError.Protocol -> RemoteLookup.Done(BarcodeLookup.Failed)
        }

    private suspend fun revalidateInBackground(gtin14: String, cached: Food) {
        val recentlyChecked = cached.cachedAt?.let { clock.nowMillis() - it < MEMO_MILLIS } == true
        if (recentlyChecked) return
        // Registered before it starts, so a sign-out right now can still cancel it.
        val job = scope.launch(start = CoroutineStart.LAZY) { revalidate(gtin14, cached) }
        memoLock.withLock { revalidations += job }
        job.invokeOnCompletion { scope.launch { memoLock.withLock { revalidations -= job } } }
        job.start()
    }

    private suspend fun refresh(
        answer: GtinAnswer.Found,
        cached: Food,
        owner: String?,
    ) {
        if (answer.food.owned) {
            requestPull() // an own food comes by sync, never through the cache
            return
        }
        // The code now belongs to another food: the old copy must not keep answering for it.
        if (answer.food.id != cached.id) catalog.retire(cached.id)
        catalog.cache(answer.food, answer.etag, owner)
    }

    private suspend fun revalidate(gtin14: String, cached: Food) {
        val owner = guard.ownerUserId()
        when (val response = api.byGtin(gtin14, cached.catalogEtag)) {
            is CatalogResult.Success -> {
                when (val answer = response.value) {
                    GtinAnswer.NotModified -> {
                        catalog.touch(cached.id)
                    }

                    is GtinAnswer.Found -> {
                        refresh(answer, cached, owner)
                    }

                    // The catalog no longer has it (withdrawn or hidden): the copy goes, or stays only for the
                    // entries and recipes that already use it.
                    GtinAnswer.NotFound -> {
                        catalog.retire(cached.id)
                    }

                    is GtinAnswer.NeedsReview -> {
                        Unit
                    }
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
        if (!reusable) return
        memoLock.withLock {
            val now = clock.nowMillis()
            memo.entries.removeAll { now - it.value.first >= MEMO_MILLIS }
            while (memo.size >= MAX_MEMO_ENTRIES) memo.remove(memo.keys.first())
            memo[gtin14] = now to result
        }
    }
}

internal fun isGtin14(code: String): Boolean = code.length == GTIN14_LENGTH && code.all { it in '0'..'9' }

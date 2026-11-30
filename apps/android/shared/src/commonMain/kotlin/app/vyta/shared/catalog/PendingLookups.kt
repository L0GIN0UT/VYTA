package app.vyta.shared.catalog

import app.vyta.shared.common.AppClock
import app.vyta.shared.db.OWNER_KEY
import app.vyta.shared.db.Pending_lookups
import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** A scanned code waiting for the network; [gtin14] is a public product code, never a raw marking code. */
data class PendingLookup(
    val gtin14: String,
    val createdAt: Long,
    val attempts: Int,
    val nextAttemptAt: Long,
)

/** Retry policy of deferred lookups. */
object PendingLookupPolicy {
    const val BASE_DELAY_MILLIS = 60_000L
    const val MAX_DELAY_MILLIS = 6 * 60 * 60 * 1000L
    const val MAX_ATTEMPTS = 10
    const val TTL_MILLIS = 7 * 24 * 60 * 60 * 1000L
    const val MAX_ROWS = 50

    /** Exponential backoff from one minute up to six hours; [attempts] is the number of failures so far. */
    fun delayAfter(attempts: Int): Long {
        val shift = (attempts - 1).coerceIn(0, Int.SIZE_BITS - 2)
        return minOf(BASE_DELAY_MILLIS shl shift, MAX_DELAY_MILLIS)
    }
}

interface PendingLookupStore {
    /**
     * Remembers [gtin14] (idempotent), dropping expired rows and the oldest ones beyond the cap. The code is due at
     * once, or at [notBeforeMillis] when the server asked to wait: the first retry happens as soon as the network is
     * back (or the background loop next looks). Nothing is written when [ownerAtStart] is no longer the signed-in
     * user: the previous account's code must not end up in the next account's queue.
     */
    suspend fun defer(
        gtin14: String,
        ownerAtStart: String?,
        notBeforeMillis: Long = 0L,
    )

    /** When the next deferred code is due (epoch ms); null when none is waiting. */
    suspend fun nextDueAt(): Long?

    /** Puts a code off by [delayMillis] without counting an attempt (the session is not ready, say). */
    suspend fun postpone(gtin14: String, delayMillis: Long)

    suspend fun due(limit: Int): List<PendingLookup>

    suspend fun count(): Long

    suspend fun resolved(gtin14: String)

    /** Records a failed retry: backs off, or drops the row after the last attempt; a larger server delay wins. */
    suspend fun failed(gtin14: String, retryAfterMillis: Long? = null)

    /** Drops rows older than the time-to-live. */
    suspend fun expire()
}

class SqlDelightPendingLookupStore(
    private val database: VytaDatabase,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : PendingLookupStore {
    private val queries get() = database.pendingLookupQueries

    override suspend fun defer(
        gtin14: String,
        ownerAtStart: String?,
        notBeforeMillis: Long,
    ) {
        withContext(dispatcher) {
            database.transaction {
                val owner = database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull()
                if (owner != ownerAtStart) return@transaction
                val now = clock.nowMillis()
                queries.deleteExpiredPendingLookups(now - PendingLookupPolicy.TTL_MILLIS)
                queries.insertPendingLookup(gtin14, now, maxOf(now, notBeforeMillis))
                queries.deleteOldestPendingLookupsBeyond(PendingLookupPolicy.MAX_ROWS.toLong())
            }
        }
    }

    override suspend fun nextDueAt(): Long? =
        withContext(dispatcher) { queries.nextPendingLookupDue().executeAsOne().MIN }

    override suspend fun postpone(gtin14: String, delayMillis: Long) {
        withContext(dispatcher) {
            database.transaction {
                val row = queries.selectPendingLookup(gtin14).executeAsOneOrNull() ?: return@transaction
                queries.reschedulePendingLookup(row.attempts, clock.nowMillis() + delayMillis, gtin14)
            }
        }
    }

    override suspend fun due(limit: Int): List<PendingLookup> =
        withContext(dispatcher) {
            queries.selectDuePendingLookups(clock.nowMillis(), limit.toLong()).executeAsList().map { it.toDomain() }
        }

    override suspend fun count(): Long = withContext(dispatcher) { queries.countPendingLookups().executeAsOne() }

    override suspend fun resolved(gtin14: String) {
        withContext(dispatcher) { queries.deletePendingLookup(gtin14) }
    }

    override suspend fun failed(gtin14: String, retryAfterMillis: Long?) {
        withContext(dispatcher) {
            database.transaction {
                val row = queries.selectPendingLookup(gtin14).executeAsOneOrNull() ?: return@transaction
                val attempts = row.attempts.toInt() + 1
                if (attempts >= PendingLookupPolicy.MAX_ATTEMPTS) {
                    queries.deletePendingLookup(gtin14)
                } else {
                    val delay = maxOf(PendingLookupPolicy.delayAfter(attempts), retryAfterMillis ?: 0L)
                    queries.reschedulePendingLookup(attempts.toLong(), clock.nowMillis() + delay, gtin14)
                }
            }
        }
    }

    override suspend fun expire() {
        withContext(dispatcher) {
            queries.deleteExpiredPendingLookups(clock.nowMillis() - PendingLookupPolicy.TTL_MILLIS)
        }
    }
}

private fun Pending_lookups.toDomain() = PendingLookup(gtin14, created_at, attempts.toInt(), next_attempt_at)

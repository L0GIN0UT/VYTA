package app.vyta.shared.sync

import app.vyta.shared.db.OWNER_KEY
import app.vyta.shared.db.Outbox
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** [pushed] counts applied and stale ops (both leave the outbox); [remaining] is true if the batch cap was hit. */
data class PushStats(
    val pushed: Int,
    val rejected: Int,
    val remaining: Boolean,
)

/**
 * Sends the pending outbox in order, in batches, and applies the per-op results in one transaction:
 * applied/stale ops are deleted (a stale answer also carries the winning server row, applied in the same
 * transaction so the device converges without waiting for a pull), rejected ops are parked as `dead`
 * (`parked` for an entity the server does not know) with the code of the server.
 *
 * Failures that say nothing about the operations (network, 408, 429, 5xx) only count attempts for
 * diagnostics; the ops stay pending. A deterministic 4xx for a whole batch (400/413/422) splits the batch in
 * half until the single poisoned op is found, and only that op is dead-lettered.
 */
@Suppress("TooManyFunctions") // one cohesive state machine around a single batch
class OutboxPusher(
    private val database: VytaDatabase,
    private val api: SyncApi,
    private val dispatcher: CoroutineDispatcher,
    private val maxBatchesPerRun: Int = MAX_PUSH_BATCHES_PER_RUN,
) {
    private val queries get() = database.outboxQueries
    private val appliers = entityAppliers()

    private class Run(
        val userId: String,
        val mayPush: suspend () -> Boolean,
    ) {
        /** HTTP requests made so far; bounds a run including every bisection step. */
        var requests = 0

        fun outOfBudget(max: Int) = requests >= max
    }

    private class Batch(
        val rows: Map<String, Outbox>,
        val ops: List<PushOpDto>,
    ) {
        fun halves(): Pair<Batch, Batch> {
            val middle = ops.size / 2
            return part(ops.subList(0, middle)) to part(ops.subList(middle, ops.size))
        }

        private fun part(range: List<PushOpDto>): Batch {
            val keys = range.map { it.opId }.toSet()
            return Batch(rows.filterKeys { it in keys }, range)
        }
    }

    private fun hasBudget(run: Run, batches: Int) = batches < maxBatchesPerRun && !run.outOfBudget(maxBatchesPerRun)

    suspend fun hasPending(): Boolean = withContext(dispatcher) { queries.countPending().executeAsOne() > 0 }

    /** [mayPush] is asked before every request so a logout or account switch stops the run at once. */
    suspend fun pushAll(userId: String, mayPush: suspend () -> Boolean = { true }): SyncResult<PushStats> {
        val run = Run(userId, mayPush)
        var pushed = 0
        var rejected = 0
        var failure: SyncResult.Failure? = null
        var drained = false
        var batches = 0
        while (failure == null && !drained && hasBudget(run, batches)) {
            batches++
            val batch = nextBatch()
            if (batch == null) {
                drained = true
            } else if (batch.ops.isNotEmpty()) {
                when (val result = send(run, batch)) {
                    is SyncResult.Failure -> {
                        failure = result
                    }

                    is SyncResult.Success -> {
                        pushed += result.value.first
                        rejected += result.value.second
                    }
                }
            }
        }
        val remaining = !drained && failure == null && hasPending()
        return failure ?: SyncResult.Success(PushStats(pushed, rejected, remaining))
    }

    /** Null when nothing is pending. Corrupt payloads are parked as dead and left out of the batch. */
    private suspend fun nextBatch(): Batch? =
        withContext(dispatcher) {
            val pending = queries.selectPending(BATCH_SIZE.toLong()).executeAsList()
            if (pending.isEmpty()) return@withContext null
            val rows = LinkedHashMap<String, Outbox>()
            val ops = mutableListOf<PushOpDto>()
            var bytes = 0
            for (row in pending) {
                val payload = parsePayload(row.payload)
                if (payload == null) {
                    queries.markDeadWithError(BAD_PAYLOAD, row.op_id)
                } else {
                    bytes += row.payload.encodeToByteArray().size
                    if (ops.isNotEmpty() && bytes > MAX_BATCH_BYTES) break
                    rows[row.op_id] = row
                    ops += PushOpDto(row.op_id, row.entity, row.entity_id, row.op_type, payload)
                }
            }
            Batch(rows, ops)
        }

    private fun parsePayload(json: String): JsonObject? =
        try {
            VytaJson.parseToJsonElement(json).jsonObject
        } catch (ignored: SerializationException) {
            null
        } catch (ignored: IllegalArgumentException) {
            null
        }

    private suspend fun send(run: Run, batch: Batch): SyncResult<Pair<Int, Int>> {
        if (!run.mayPush()) return SyncResult.Failure(SyncError.OwnerChanged)
        // Out of request budget (bisection included): the rest stays pending for the next run.
        if (run.requests >= maxBatchesPerRun) return SyncResult.Success(0 to 0)
        run.requests++
        return when (val response = api.push(batch.ops)) {
            is SyncResult.Success -> record(run, batch, response.value)
            is SyncResult.Failure -> handleFailure(run, batch, response)
        }
    }

    private suspend fun handleFailure(
        run: Run,
        batch: Batch,
        failure: SyncResult.Failure,
    ): SyncResult<Pair<Int, Int>> {
        val error = failure.error
        return when {
            error is SyncError.BodyRejected -> {
                isolatePoisonedOps(run, batch, error)
            }

            error.isTransient() -> {
                countAttempt(batch, label(error))
                failure
            }

            else -> {
                failure
            }
        }
    }

    /** A deterministic 4xx without per-op results: bisect until the single op that causes it is found. */
    private suspend fun isolatePoisonedOps(
        run: Run,
        batch: Batch,
        error: SyncError.BodyRejected,
    ): SyncResult<Pair<Int, Int>> {
        if (batch.ops.size == 1) {
            withContext(dispatcher) { queries.markDeadWithError(label(error), batch.ops.single().opId) }
            return SyncResult.Success(0 to 1)
        }
        val (first, second) = batch.halves()
        val left = send(run, first)
        if (left is SyncResult.Failure) return left
        val right = send(run, second)
        return if (right is SyncResult.Success && left is SyncResult.Success) {
            SyncResult.Success(left.value.first + right.value.first to left.value.second + right.value.second)
        } else {
            right
        }
    }

    private fun label(error: SyncError): String =
        when (error) {
            is SyncError.Server -> "server_${error.status}"
            is SyncError.BodyRejected -> "server_${error.status}"
            is SyncError.RateLimited -> "rate_limited"
            else -> NETWORK
        }

    private suspend fun countAttempt(batch: Batch, label: String) {
        withContext(dispatcher) {
            database.transaction { batch.rows.keys.forEach { queries.recordFailure(label, it) } }
        }
    }

    private suspend fun record(
        run: Run,
        batch: Batch,
        response: PushResponse,
    ): SyncResult<Pair<Int, Int>> {
        val byOp = response.results.associateBy { it.opId }
        val valid =
            response.results.size == batch.ops.size &&
                byOp.keys == batch.rows.keys &&
                byOp.values.all { it.status in KNOWN_STATUSES }
        if (!valid) return SyncResult.Failure(SyncError.Protocol("push results do not match the sent ops"))
        return withContext(dispatcher) {
            database.transactionWithResult {
                val owner = database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull()
                if (owner != run.userId) {
                    SyncResult.Failure(SyncError.OwnerChanged)
                } else {
                    var rejected = 0
                    batch.ops.forEach { sent ->
                        val result = byOp.getValue(sent.opId)
                        if (result.status == PushStatus.REJECTED) {
                            rejected++
                            reject(sent.opId, result.code)
                        } else {
                            queries.deleteByOpId(sent.opId)
                        }
                        // The winning row of a stale or rejected op; applied after the op left the pending set.
                        result.current?.let { applyCurrent(run.userId, it) }
                    }
                    SyncResult.Success(batch.ops.size - rejected to rejected)
                }
            }
        }
    }

    private fun reject(opId: String, code: String?) {
        if (code == PushStatus.UNKNOWN_ENTITY) {
            queries.parkWithError(PushStatus.UNKNOWN_ENTITY, opId)
        } else {
            queries.markDeadWithError(code ?: REJECTED_FALLBACK, opId)
        }
    }

    /** Applies the winning row like a pull would, after the stale op itself left the outbox. */
    private fun applyCurrent(userId: String, change: PullChangeDto) {
        appliers[change.entity]?.apply(ApplyContext(database, userId), change)
    }

    companion object {
        const val BATCH_SIZE = 50
        const val MAX_BATCH_BYTES = 200 * 1024
        const val MAX_PUSH_BATCHES_PER_RUN = 20

        private const val BAD_PAYLOAD = "bad_payload"
        private const val REJECTED_FALLBACK = "rejected"
        private const val NETWORK = "network"
        private val KNOWN_STATUSES = setOf(PushStatus.APPLIED, PushStatus.STALE, PushStatus.REJECTED)
    }
}

package app.vyta.shared.sync

import app.vyta.shared.db.OWNER_KEY
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

sealed interface PageResult {
    data class Applied(
        val applied: Int,
        val skipped: Int,
    ) : PageResult

    /** The local data no longer belongs to the user the sync was started for; nothing was written. */
    data object OwnerMismatch : PageResult
}

/** Server-controlled strings are cut before they reach the log. */
private const val LOG_FIELD_MAX = 32

internal enum class ApplyOutcome { APPLIED, KEPT_LOCAL, INVALID, UNKNOWN_ENTITY }

internal class ApplyContext(
    val database: VytaDatabase,
    val ownerId: String,
)

internal data class LocalVersion(
    val updatedAt: Long,
    val deletedAt: Long?,
)

/** The pulled row's position in the conflict order: `(updatedAt, opId)`, plus whether it is a tombstone. */
internal data class ServerVersion(
    val updatedAt: Long,
    val deleted: Boolean,
    val opId: String,
)

/** Describes how one synced entity is decoded, validated, looked up and written. */
internal interface RowSpec<P : Any> {
    val entity: OutboxEntity
    val serializer: KSerializer<P>

    /** Primary key as it appears in `entity_id`. */
    fun key(row: P): String

    fun updatedAt(row: P): Long

    /** Null for entities without tombstones. */
    fun deletedAt(row: P): Long?

    /** Mirror of the local CHECK constraints (see [PulledRowValidator]). */
    fun isValid(row: P): Boolean

    fun local(database: VytaDatabase, row: P): LocalVersion?

    fun write(context: ApplyContext, row: P)
}

internal fun interface EntityApplier {
    fun apply(context: ApplyContext, change: PullChangeDto): ApplyOutcome
}

internal class TypedApplier<P : Any>(
    private val spec: RowSpec<P>,
) : EntityApplier {
    override fun apply(context: ApplyContext, change: PullChangeDto): ApplyOutcome {
        val row = decode(change.data)
        val deletedAt = row?.let(spec::deletedAt)
        val wellFormed =
            row != null &&
                spec.key(row) == change.entityId &&
                (deletedAt == null || deletedAt == spec.updatedAt(row)) &&
                spec.isValid(row)
        return if (row == null || !wellFormed) {
            ApplyOutcome.INVALID
        } else {
            val pending =
                context.database.outboxQueries
                    .selectLatestPendingFor(spec.entity.dbValue, change.entityId)
                    .executeAsOneOrNull()
            val shouldApply =
                shouldApply(
                    entity = spec.entity,
                    local = spec.local(context.database, row),
                    server = ServerVersion(spec.updatedAt(row), deletedAt != null, change.opId),
                    pendingOpId = pending?.op_id,
                    deleteOpOutstanding = deleteOutstanding(context, change.entityId),
                )
            if (shouldApply) {
                spec.write(context, row)
                ApplyOutcome.APPLIED
            } else {
                ApplyOutcome.KEPT_LOCAL
            }
        }
    }

    private fun deleteOutstanding(context: ApplyContext, entityId: String): Boolean =
        context.database.outboxQueries
            .countOutstandingDeleteOps(spec.entity.dbValue, entityId)
            .executeAsOne() > 0

    private fun decode(data: JsonObject): P? =
        try {
            VytaJson.decodeFromJsonElement(spec.serializer, data)
        } catch (ignored: SerializationException) {
            null
        } catch (ignored: IllegalArgumentException) {
            null
        }
}

/**
 * Conflict rule for a pulled row (docs/architecture.md section 6):
 * - a server tombstone always wins (delete-wins), also over a local tombstone, so both sides end up with the
 *   server's row;
 * - a live server row does not revive a local tombstone while our delete is still pending or parked (the user's
 *   intent is not lost yet); once that delete is gone or dead the server is authoritative again;
 * - favorites and weigh-ins (keyed by day, so a later weigh-in must be able to revive a deleted day) are the
 *   exception: plain last-write-wins in both directions, so neither tombstone is special;
 * - without a pending local op the server is authoritative and the row is applied unconditionally;
 * - with a pending op the server row wins only if `(updated_at, op_id)` is greater than the local one.
 */
internal fun shouldApply(
    entity: OutboxEntity,
    local: LocalVersion?,
    server: ServerVersion,
    pendingOpId: String?,
    deleteOpOutstanding: Boolean,
): Boolean {
    val plainLww = entity == OutboxEntity.FAVORITE || entity == OutboxEntity.WEIGHT_ENTRY
    return when {
        !plainLww && server.deleted -> true
        !plainLww && local?.deletedAt != null && deleteOpOutstanding -> false
        local == null || pendingOpId == null -> true
        server.updatedAt != local.updatedAt -> server.updatedAt > local.updatedAt
        else -> server.opId > pendingOpId
    }
}

/**
 * Applies one pull page in a single transaction together with the new cursor, so an interrupted page leaves
 * neither partial rows nor an advanced cursor. Never touches the outbox: pulled rows are not local mutations.
 */
class PullApplier(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
    private val logger: SyncLogger,
) {
    private val appliers: Map<String, EntityApplier> = entityAppliers()

    suspend fun apply(userId: String, page: PullResponse): PageResult =
        withContext(dispatcher) {
            database.transactionWithResult {
                val owner = database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull()
                if (owner != userId) {
                    PageResult.OwnerMismatch
                } else {
                    val context = ApplyContext(database, userId)
                    val outcomes = page.changes.map { change -> change to applyChange(context, change) }
                    database.syncStateQueries.upsertState(SyncStateStore.PULL_CURSOR, page.nextCursor)
                    outcomes.filter { it.second.isLogged() }.forEach { (change, outcome) ->
                        val entity = change.entity.take(LOG_FIELD_MAX)
                        val entityId = change.entityId.take(LOG_FIELD_MAX)
                        logger.warn("pull skipped $entity/$entityId: $outcome")
                    }
                    // A skipped row may become valid after an app upgrade: remember to re-pull from the start.
                    if (outcomes.any { it.second.isLogged() }) {
                        database.syncStateQueries.upsertState(SyncStateStore.PULL_SKIPPED, "1")
                    }
                    PageResult.Applied(
                        applied = outcomes.count { it.second == ApplyOutcome.APPLIED },
                        skipped = outcomes.count { it.second != ApplyOutcome.APPLIED },
                    )
                }
            }
        }

    private fun applyChange(context: ApplyContext, change: PullChangeDto): ApplyOutcome =
        appliers[change.entity]?.apply(context, change) ?: ApplyOutcome.UNKNOWN_ENTITY

    private fun ApplyOutcome.isLogged() = this == ApplyOutcome.INVALID || this == ApplyOutcome.UNKNOWN_ENTITY
}

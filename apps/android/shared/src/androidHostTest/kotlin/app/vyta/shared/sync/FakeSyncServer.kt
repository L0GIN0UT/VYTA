package app.vyta.shared.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Test-only model of the server rules from docs/architecture.md section 6 (a single user): change counter,
 * op replay by `op_id`, delete-wins tombstones, `(updated_at, op_id)` last-write-wins, favorites as plain
 * last-write-wins, cursor paging. `unknown_entity` and `op_id_reused` answers are not stored for replay.
 */
class FakeSyncServer : SyncApi {
    private data class Key(
        val entity: String,
        val id: String,
    )

    private data class Row(
        val payload: JsonObject,
        val updatedAt: Long,
        val deleted: Boolean,
        val opId: String,
        val seq: Long,
    )

    private val knownEntities =
        setOf(
            "food",
            "food_unit",
            "favorite",
            "recipe",
            "recipe_item",
            "diary_entry",
            "diary_day",
            "water_entry",
            "meal_slot",
            "profile",
            "goal_plan",
            "weight_entry",
        )
    private val rows = mutableMapOf<Key, Row>()
    private val replay = mutableMapOf<String, Pair<PushOpDto, PushResultDto>>()
    private var lastSeq = 0L

    private companion object {
        const val CLOCK_TOLERANCE_MILLIS = 5 * 60 * 1000L
    }

    /** Number of upcoming pushes that are applied but whose response is lost on the wire. */
    var loseResponses = 0

    /** Server clock; null disables the future-timestamp clamp. */
    var nowMillis: (() -> Long)? = null

    fun row(entity: String, id: String): JsonObject? = rows[Key(entity, id)]?.payload

    fun snapshot(): Map<String, JsonObject> =
        rows.entries.associate {
            "${it.key.entity}/${it.key.id}" to
                it.value.payload
        }

    override suspend fun push(ops: List<PushOpDto>): SyncResult<PushResponse> {
        val results = ops.map(::apply)
        if (loseResponses > 0) {
            loseResponses--
            return SyncResult.Failure(SyncError.Network)
        }
        return SyncResult.Success(PushResponse(results, serverTime = 0))
    }

    private fun apply(op: PushOpDto): PushResultDto {
        val previous = replay[op.opId]
        val result =
            when {
                op.entity !in knownEntities -> rejected(op, "unknown_entity")
                previous != null && previous.first != op -> rejected(op, "op_id_reused")
                previous != null -> previous.second
                else -> decide(op).also { replay[op.opId] = op to it }
            }
        return withCurrent(result, op)
    }

    /** Like the real server: stale and rejected answers carry the row as it is NOW (also on a replay). */
    private fun withCurrent(result: PushResultDto, op: PushOpDto): PushResultDto {
        val row = rows[Key(op.entity, op.entityId)]
        return if (result.status != PushStatus.APPLIED && row != null) {
            result.copy(current = PullChangeDto(op.entity, op.entityId, row.opId, row.payload))
        } else {
            result
        }
    }

    private fun rejected(op: PushOpDto, code: String) = PushResultDto(op.opId, PushStatus.REJECTED, code = code)

    private fun decide(op: PushOpDto): PushResultDto {
        val key = Key(op.entity, op.entityId)
        val updatedAt = clamp(sentTime(op))
        val stored = rows[key]
        val isDelete = op.opType == "delete"
        val plainLww = op.entity == "favorite"
        val newer =
            stored == null || updatedAt > stored.updatedAt || (updatedAt == stored.updatedAt && op.opId > stored.opId)
        return when {
            stored == null -> store(key, op, updatedAt, isDelete, keep = null)
            !plainLww && stored.deleted -> stale(op, stored)
            !plainLww && isDelete -> store(key, op, maxOf(updatedAt, stored.updatedAt), true, keep = stored)
            newer -> store(key, op, updatedAt, isDelete, keep = null)
            else -> stale(op, stored)
        }
    }

    /** A delete counts with the later of `updated_at` and `deleted_at`. */
    private fun sentTime(op: PushOpDto): Long {
        val updated =
            op.payload
                .getValue("updated_at")
                .jsonPrimitive.content
                .toLong()
        val deleted =
            op.payload["deleted_at"]
                ?.jsonPrimitive
                ?.content
                ?.toLong()
        return maxOf(updated, deleted ?: updated)
    }

    /** Server rule: a timestamp more than five minutes ahead of the server clock is replaced by the server time. */
    private fun clamp(sentAt: Long): Long {
        val now = nowMillis?.invoke() ?: return sentAt
        return if (sentAt > now + CLOCK_TOLERANCE_MILLIS) now else sentAt
    }

    private fun stale(op: PushOpDto, stored: Row) =
        PushResultDto(op.opId, PushStatus.STALE, updatedAt = stored.updatedAt)

    /** [keep] is the stored row of a delete-wins tombstone: it keeps its content and only changes the stamps. */
    private fun store(
        key: Key,
        op: PushOpDto,
        updatedAt: Long,
        deleted: Boolean,
        keep: Row?,
    ): PushResultDto {
        val stamp = JsonPrimitive(updatedAt)
        val base = keep?.payload ?: op.payload
        val withStamps =
            if (deleted) {
                base + mapOf("updated_at" to stamp, "deleted_at" to stamp)
            } else {
                base - "deleted_at" + ("updated_at" to stamp)
            }
        val createdAt = withStamps["created_at"]?.jsonPrimitive?.content?.toLong()
        val payload =
            JsonObject(
                if (createdAt != null &&
                    createdAt > updatedAt
                ) {
                    withStamps + ("created_at" to stamp)
                } else {
                    withStamps
                },
            )
        rows[key] = Row(payload, updatedAt, deleted, op.opId, ++lastSeq)
        return PushResultDto(op.opId, PushStatus.APPLIED, updatedAt = updatedAt)
    }

    override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> {
        val after = if (cursor == null) 0L else cursor.removePrefix("s").toLongOrNull()
        return when {
            after == null -> {
                SyncResult.Failure(SyncError.InvalidCursor)
            }

            after > lastSeq -> {
                SyncResult.Failure(SyncError.CursorReset)
            }

            else -> {
                val page = rows.entries.filter { it.value.seq > after }.sortedBy { it.value.seq }
                val taken = page.take(limit)
                val next = taken.lastOrNull()?.value?.seq ?: after
                SyncResult.Success(
                    PullResponse(
                        taken.map { PullChangeDto(it.key.entity, it.key.id, it.value.opId, it.value.payload) },
                        "s$next",
                        hasMore = page.size > taken.size,
                    ),
                )
            }
        }
    }
}

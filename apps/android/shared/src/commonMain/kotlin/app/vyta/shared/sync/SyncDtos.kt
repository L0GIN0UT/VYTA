package app.vyta.shared.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * Wire DTOs of /v1/sync/push and /v1/sync/pull. They are encoded with `VytaJson` (snake_case names), the same
 * configuration as the outbox payloads; the contract fixture is contracts/sync/push-golden.json.
 */

/** One outbox operation; [payload] is the stored outbox payload parsed as a JSON object. */
@Serializable
data class PushOpDto(
    val opId: String,
    val entity: String,
    val entityId: String,
    val opType: String,
    val payload: JsonObject,
)

@Serializable
data class PushRequest(
    val ops: List<PushOpDto>,
)

/** [status] is `applied`, `stale` or `rejected`; [code]/[detail] are only set for `rejected`. */
@Serializable
data class PushResultDto(
    val opId: String,
    val status: String,
    val updatedAt: Long? = null,
    val code: String? = null,
    val detail: String? = null,
    /** For `stale`: the winning server row, so the client can converge without waiting for a pull. */
    val current: PullChangeDto? = null,
)

@Serializable
data class PushResponse(
    val results: List<PushResultDto>,
    val serverTime: Long? = null,
)

/** A server row; [data] has the same shape as the push payload of [entity] (tombstones carry `deleted_at`). */
@Serializable
data class PullChangeDto(
    val entity: String,
    val entityId: String,
    val opId: String,
    val data: JsonObject,
)

/** [nextCursor] is opaque; it equals the incoming cursor on an empty page. */
@Serializable
data class PullResponse(
    val changes: List<PullChangeDto>,
    val nextCursor: String,
    val hasMore: Boolean,
)

object PushStatus {
    /** Rejection code of an entity name this server does not know (an older server than the app). */
    const val UNKNOWN_ENTITY = "unknown_entity"

    const val APPLIED = "applied"
    const val STALE = "stale"
    const val REJECTED = "rejected"
}

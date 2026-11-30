package app.vyta.shared.weight

import app.vyta.shared.db.Weight_entries
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** One weigh-in of a local calendar day; a day has at most one. [weightKg] is rounded to 0.1 kg. */
data class WeightEntry(
    val date: LocalDate,
    val weightKg: Double,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Wire payload of `weight_entry`; `entity_id` is [date]. A delete carries the stored weight and
 * `deletedAt == updatedAt`. Field names are the snake_case contract of `/v1/sync/push` (docs/api/sync.md).
 */
@Serializable
internal data class WeightEntryPayload(
    val date: String,
    val weightKg: Double,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

internal fun Weight_entries.toPayload() = WeightEntryPayload(date, weight_kg, created_at, updated_at, deleted_at)

internal fun WeightEntryPayload.toRow() = Weight_entries(date, weightKg, createdAt, updatedAt, deletedAt)

internal fun Weight_entries.toDomain() = WeightEntry(LocalDate.parse(date), weight_kg, created_at, updated_at)

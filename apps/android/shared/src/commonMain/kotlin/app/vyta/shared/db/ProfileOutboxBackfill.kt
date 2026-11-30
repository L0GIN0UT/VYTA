@file:Suppress("MagicNumber", "TooManyFunctions") // column positions and one small helper per SELECT/INSERT below

package app.vyta.shared.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.PROFILE_ENTITY_ID
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.goals.isWithinBounds
import app.vyta.shared.sync.SyncLogger

/** What [ProfileOutboxBackfill.queue] did; [skipped] counts rows that were not valid enough to be sent. */
data class BackfillResult(
    val queued: Int,
    val skipped: Int,
)

/** One operation to enqueue; [json] is null for a row that cannot be sent (unreadable or out of bounds). */
private class Candidate(
    val entity: OutboxEntity,
    val entityId: String,
    val json: String?,
)

/**
 * Runs after migration 4.sqm (see `AfterVersion(4)`): the profile and the goal plans became synced, so the rows that
 * already exist are queued as upserts (profile first, then the plans by date) with their STORED `updated_at`, so
 * they never beat a newer edit made on another device. Idempotent: an entity that already has an outbox row (any
 * status) is left alone. A row that would not pass the server's bounds is skipped and counted instead of being
 * queued (it would only end up dead); no failure here may abort the upgrade, so nothing is thrown for bad data.
 * Plain SQL on purpose: the generated queries describe the CURRENT schema, a callback must not depend on it.
 */
object ProfileOutboxBackfill {
    fun queue(
        driver: SqlDriver,
        ids: IdGenerator,
        clock: AppClock,
    ): BackfillResult {
        val now = clock.nowMillis()
        var queued = 0
        var skipped = 0
        (readProfile(driver) + readPlans(driver)).forEach { candidate ->
            val json = candidate.json
            if (json == null) {
                skipped++
            } else if (!hasOp(driver, candidate)) {
                insertOp(driver, ids.newId(), candidate, json, now)
                queued++
            }
        }
        return BackfillResult(queued, skipped)
    }
}

/**
 * The `AfterVersion(4)` step: [ProfileOutboxBackfill.queue] that never fails the upgrade. A problem is logged by class
 * name only (no data) and leaves [SyncStateStore.PROFILE_BACKFILL_PENDING], so the sync engine repeats the
 * idempotent backfill on its next runs until it succeeds.
 */
@Suppress("TooGenericExceptionCaught")
internal fun backfillProfileOutbox(
    driver: SqlDriver,
    ids: IdGenerator,
    clock: AppClock,
    logger: SyncLogger,
) {
    try {
        val result = ProfileOutboxBackfill.queue(driver, ids, clock)
        if (result.skipped > 0) logger.warn("profile backfill skipped ${result.skipped} invalid row(s)")
    } catch (e: RuntimeException) {
        logger.warn("profile backfill failed: ${e::class.simpleName}")
        try {
            markBackfillPending(driver)
        } catch (marker: RuntimeException) {
            // The same trouble may stop the marker too: the upgrade still must not fail.
            logger.warn("profile backfill marker failed: ${marker::class.simpleName}")
        }
    }
}

private fun markBackfillPending(driver: SqlDriver) {
    driver.execute(null, "INSERT OR REPLACE INTO sync_state (key, value) VALUES (?, ?)", 2) {
        bindString(0, SyncStateStore.PROFILE_BACKFILL_PENDING)
        bindString(1, "1")
    }
}

private fun hasOp(driver: SqlDriver, candidate: Candidate): Boolean =
    driver
        .executeQuery(
            null,
            "SELECT COUNT(*) FROM outbox WHERE entity = ? AND entity_id = ?",
            { cursor -> QueryResult.Value(cursor.next().value && (cursor.getLong(0) ?: 0L) > 0L) },
            2,
        ) {
            bindString(0, candidate.entity.dbValue)
            bindString(1, candidate.entityId)
        }.value

private fun insertOp(
    driver: SqlDriver,
    opId: String,
    candidate: Candidate,
    payload: String,
    createdAt: Long,
) {
    driver.execute(
        null,
        "INSERT INTO outbox (op_id, entity, entity_id, op_type, payload, created_at) VALUES (?, ?, ?, 'upsert', ?, ?)",
        5,
    ) {
        bindString(0, opId)
        bindString(1, candidate.entity.dbValue)
        bindString(2, candidate.entityId)
        bindString(3, payload)
        bindLong(4, createdAt)
    }
}

private fun readProfile(driver: SqlDriver): List<Candidate> =
    driver
        .executeQuery(
            null,
            "SELECT sex, age_years, age_recorded_on, height_cm, weight_kg, activity, updated_at FROM user_profile",
            { cursor -> QueryResult.Value(cursor.rows { readProfileRow(ColumnReader(it)) }) },
            0,
        ).value

private fun readProfileRow(row: ColumnReader): Candidate {
    val payload =
        ProfilePayload(
            sex = row.string(0),
            ageYears = row.long(1).toInt(),
            ageRecordedOn = row.string(2),
            heightCm = row.double(3),
            weightKg = row.double(4),
            activity = row.string(5),
            updatedAt = row.long(6),
        )
    return Candidate(
        OutboxEntity.PROFILE,
        PROFILE_ENTITY_ID,
        payload.takeIf { row.complete && it.isWithinBounds() }?.encode(),
    )
}

private fun readPlans(driver: SqlDriver): List<Candidate> =
    driver
        .executeQuery(
            null,
            "SELECT id, valid_from, goal_type, rate_kg_week, effective_rate_kg_week, protein_g_kg, fat_g_kg, " +
                "bmr, tdee, kcal_target, protein_g, fat_g, carb_g, below_floor_confirmed, target_weight_kg, " +
                "created_at, updated_at FROM goal_plans ORDER BY valid_from",
            { cursor -> QueryResult.Value(cursor.rows { readPlanRow(ColumnReader(it)) }) },
            0,
        ).value

private fun readPlanRow(row: ColumnReader): Candidate {
    val payload =
        GoalPlanPayload(
            id = row.string(0),
            validFrom = row.string(1),
            goalType = row.string(2),
            rateKgWeek = row.double(3),
            effectiveRateKgWeek = row.double(4),
            proteinGKg = row.double(5),
            fatGKg = row.double(6),
            bmr = row.double(7),
            tdee = row.double(8),
            kcalTarget = row.long(9).toInt(),
            proteinG = row.long(10).toInt(),
            fatG = row.long(11).toInt(),
            carbG = row.long(12).toInt(),
            belowFloorConfirmed = row.long(13) == 1L,
            targetWeightKg = row.optionalDouble(14),
            createdAt = row.long(15),
            updatedAt = row.long(16),
        )
    return Candidate(
        OutboxEntity.GOAL_PLAN,
        payload.validFrom,
        payload.takeIf { row.complete && it.isWithinBounds() }?.encode(),
    )
}

private fun ProfilePayload.encode(): String = VytaJson.encodeToString(ProfilePayload.serializer(), this)

private fun GoalPlanPayload.encode(): String = VytaJson.encodeToString(GoalPlanPayload.serializer(), this)

private fun <T> SqlCursor.rows(read: (SqlCursor) -> T): List<T> {
    val found = mutableListOf<T>()
    while (next().value) found += read(this)
    return found
}

/** Reads the columns of one row; an unexpected NULL marks the row incomplete instead of throwing. */
private class ColumnReader(
    private val cursor: SqlCursor,
) {
    var complete = true
        private set

    fun string(index: Int): String = cursor.getString(index) ?: missing("")

    fun long(index: Int): Long = cursor.getLong(index) ?: missing(0L)

    fun double(index: Int): Double = cursor.getDouble(index) ?: missing(0.0)

    fun optionalDouble(index: Int): Double? = cursor.getDouble(index)

    private fun <T> missing(placeholder: T): T {
        complete = false
        return placeholder
    }
}

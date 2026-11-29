@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.WaterEntryPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A local tombstone survives a live server row only while our own delete is still outstanding (pending or
 * parked). Once that delete is acknowledged or dead, the server is authoritative again.
 */
class PullTombstoneRulesTest : DbTest() {
    private val logger = RecordingSyncLogger()
    private val applier get() = PullApplier(env.database, Dispatchers.Unconfined, logger)

    private fun liveRow(
        id: String,
        updatedAt: Long,
        ml: Int = 777,
    ) = PullChangeDto(
        OutboxEntity.WATER_ENTRY.dbValue,
        id,
        "op-server",
        VytaJson
            .encodeToJsonElement(
                WaterEntryPayload.serializer(),
                WaterEntryPayload(id, "2026-03-10", ml, 1, updatedAt),
            ).jsonObject,
    )

    /** A tombstoned water entry whose upsert was acknowledged; returns its id and the delete op id. */
    private suspend fun tombstonedWithDeleteOp(): Pair<String, String> {
        env.guard.onLogin("user-1")
        val water = env.diary.addWater(DAY, 200)
        env.diary.undoLastWater(DAY)
        val ops = env.outbox()
        env.database.outboxQueries.deleteByOpId(ops.first { it.op_type == "upsert" }.op_id)
        return water.id to ops.first { it.op_type == "delete" }.op_id
    }

    private suspend fun pull(change: PullChangeDto) = applier.apply("user-1", PullResponse(listOf(change), "c", false))

    private fun row(id: String) =
        env.database.diaryQueries
            .selectWaterAnyById(id)
            .executeAsOne()

    @Test
    fun aPendingDeleteKeepsTheTombstoneOverALiveServerRow() =
        runTest {
            val (id, _) = tombstonedWithDeleteOp()
            assertEquals(PageResult.Applied(0, 1), pull(liveRow(id, 9_999_999_999_999)))
            assertNotNull(row(id).deleted_at)
        }

    @Test
    fun aParkedDeleteKeepsTheTombstoneToo() =
        runTest {
            val (id, deleteOp) = tombstonedWithDeleteOp()
            env.database.outboxQueries.parkWithError("unknown_entity", deleteOp)
            assertEquals(PageResult.Applied(0, 1), pull(liveRow(id, 9_999_999_999_999)))
            assertNotNull(row(id).deleted_at)
        }

    @Test
    fun aDeadDeleteMustNotHideALiveServerRowForever() =
        runTest {
            val (id, deleteOp) = tombstonedWithDeleteOp()
            env.database.outboxQueries.markDeadWithError("validation_error", deleteOp)
            assertEquals(PageResult.Applied(1, 0), pull(liveRow(id, 5)))
            assertNull(row(id).deleted_at)
            assertEquals(777L, row(id).ml)
        }

    @Test
    fun anAcknowledgedDeleteLeavesTheServerAuthoritative() =
        runTest {
            val (id, deleteOp) = tombstonedWithDeleteOp()
            env.database.outboxQueries.deleteByOpId(deleteOp)
            assertEquals(PageResult.Applied(1, 0), pull(liveRow(id, 5)))
            assertNull(row(id).deleted_at)
        }

    @Test
    fun skippedRowsRememberToPullAgainAfterAnUpgrade() =
        runTest {
            env.guard.onLogin("user-1")
            pull(PullChangeDto("galaxy", "g1", "op", JsonObject(emptyMap())))
            assertEquals("1", env.syncState.get(SyncStateStore.PULL_SKIPPED))
        }

    @Test
    fun aCleanPageDoesNotSetTheSkipFlag() =
        runTest {
            env.guard.onLogin("user-1")
            pull(liveRow("w-ok", 5))
            assertNull(env.syncState.get(SyncStateStore.PULL_SKIPPED))
        }
}

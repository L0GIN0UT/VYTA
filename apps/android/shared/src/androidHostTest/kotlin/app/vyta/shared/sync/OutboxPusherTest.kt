@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val USER = "user-1"

class OutboxPusherTest : DbTest() {
    private val api = ScriptedSyncApi()
    private val pusher get() = OutboxPusher(env.database, api, Dispatchers.Unconfined)

    @BeforeTest
    fun signIn() = runTest { env.guard.onLogin(USER) }

    private fun enqueue(count: Int, payload: String = "{\"k\":1}"): List<String> =
        (1..count).map { index ->
            "op-%03d".format(index).also {
                env.database.outboxQueries.insertOp(it, "water_entry", "w$index", "upsert", payload, index.toLong())
            }
        }

    private fun winnerJson(id: String, updatedAt: Long) =
        """{"id":"$id","date":"2026-03-10","ml":999,"created_at":1,"updated_at":$updatedAt}"""

    private fun rows() = env.outbox().associateBy { it.op_id }

    @Test
    fun appliedAndStaleOpsAreDeletedAndRejectedOpsBecomeDeadWithTheCode() =
        runTest {
            val ids = enqueue(3)
            api.pushHandler = { ops ->
                SyncResult.Success(
                    PushResponse(
                        listOf(
                            result(ops[0].opId, PushStatus.APPLIED),
                            result(ops[1].opId, PushStatus.STALE),
                            result(ops[2].opId, PushStatus.REJECTED, "validation_error"),
                        ),
                    ),
                )
            }

            val outcome = pusher.pushAll(USER)

            assertEquals(SyncResult.Success(PushStats(pushed = 2, rejected = 1, remaining = false)), outcome)
            val left = rows()
            assertEquals(setOf(ids[2]), left.keys)
            assertEquals("dead", left.getValue(ids[2]).status)
            assertEquals("validation_error", left.getValue(ids[2]).last_error)
        }

    @Test
    fun opsAreSentInOutboxOrderWithPayloadAsJsonObject() =
        runTest {
            val ids = enqueue(3, payload = "{\"a\":\"b\",\"n\":5}")
            pusher.pushAll(USER)

            val sent = api.pushes.single()
            assertEquals(ids, sent.map { it.opId })
            assertEquals(
                "b",
                sent[0]
                    .payload
                    .getValue("a")
                    .jsonPrimitive.content,
            )
            assertEquals("water_entry", sent[0].entity)
            assertEquals("w1", sent[0].entityId)
            assertEquals("upsert", sent[0].opType)
            assertTrue(sent[0].payload.jsonObject.isNotEmpty())
        }

    @Test
    fun resultMapIsKeyedByOpIdSoOrderOfResultsDoesNotMatter() =
        runTest {
            val ids = enqueue(2)
            api.pushHandler = { ops ->
                SyncResult.Success(
                    PushResponse(
                        listOf(
                            result(ops[1].opId, PushStatus.REJECTED, "not_found"),
                            result(ops[0].opId, PushStatus.APPLIED),
                        ),
                    ),
                )
            }
            pusher.pushAll(USER)
            assertEquals(setOf(ids[1]), rows().keys)
        }

    @Test
    fun resultCountMismatchIsAProtocolErrorAndNothingIsDeleted() =
        runTest {
            enqueue(3)
            api.pushHandler = { ops -> SyncResult.Success(PushResponse(listOf(result(ops[0].opId, "applied")))) }

            val outcome = pusher.pushAll(USER)

            assertIs<SyncResult.Failure>(outcome)
            assertIs<SyncError.Protocol>(outcome.error)
            assertEquals(3, env.outbox().size)
            assertTrue(env.outbox().all { it.status == "pending" })
        }

    @Test
    fun unknownResultOrUnknownStatusIsAProtocolError() =
        runTest {
            enqueue(1)
            api.pushHandler = { SyncResult.Success(PushResponse(listOf(result("other-op", "applied")))) }
            assertIs<SyncError.Protocol>((pusher.pushAll(USER) as SyncResult.Failure).error)

            api.pushHandler = { ops -> SyncResult.Success(PushResponse(listOf(result(ops[0].opId, "weird")))) }
            assertIs<SyncError.Protocol>((pusher.pushAll(USER) as SyncResult.Failure).error)
            assertEquals(1, env.outbox().size)
        }

    @Test
    fun transportFailuresCountAttemptsButNeverKillTheOp() =
        runTest {
            enqueue(2)
            api.pushHandler = { SyncResult.Failure(SyncError.Network) }

            repeat(25) { assertEquals(SyncResult.Failure(SyncError.Network), pusher.pushAll(USER)) }

            assertTrue(env.outbox().all { it.status == "pending" && it.attempts == 25L })
        }

    @Test
    fun transientFailuresNeverDeadLetterAnOpHoweverOftenTheyRepeat() =
        runTest {
            enqueue(3)
            listOf(503, 500, 502, 504, 520, 522, 511, 408, 429).forEach { status ->
                api.pushHandler = { SyncResult.Failure(mapSyncProblem(status, "sync_busy", 5)) }
                repeat(25) { pusher.pushAll(USER) }
            }
            assertTrue(env.outbox().all { it.status == "pending" })
            assertTrue(env.outbox().all { it.attempts > 0 })
        }

    @Test
    fun aPoisonedOpAmongFiftyIsIsolatedAndOnlyItIsDead() =
        runTest {
            val ids = enqueue(50)
            val poison = ids[17]
            api.pushHandler = { ops ->
                if (ops.any { it.opId == poison }) {
                    SyncResult.Failure(SyncError.BodyRejected(422, "validation_error"))
                } else {
                    SyncResult.Success(allApplied(ops))
                }
            }

            val outcome = pusher.pushAll(USER)

            assertEquals(SyncResult.Success(PushStats(pushed = 49, rejected = 1, remaining = false)), outcome)
            val left = env.outbox().single()
            assertEquals(poison, left.op_id)
            assertEquals("dead", left.status)
            assertEquals("server_422", left.last_error)
        }

    @Test
    fun unknownEntityIsParkedNotDeadAndComesBackWhenRequeued() =
        runTest {
            val ids = enqueue(2)
            api.pushHandler = { ops ->
                SyncResult.Success(
                    PushResponse(
                        listOf(
                            result(ops[0].opId, PushStatus.REJECTED, "unknown_entity"),
                            result(ops[1].opId, PushStatus.REJECTED, "validation_error"),
                        ),
                    ),
                )
            }
            pusher.pushAll(USER)
            assertEquals("parked", rows().getValue(ids[0]).status)
            assertEquals("dead", rows().getValue(ids[1]).status)

            api.pushHandler = { ops -> SyncResult.Success(allApplied(ops)) }
            pusher.pushAll(USER)
            assertEquals(0, api.pushes.size - 1, "parked and dead ops are not sent again")

            RequeueDeadOps(env.database, Dispatchers.Unconfined)(RequeueDeadOps.ON_UPGRADE_CODES)
            assertEquals("pending", rows().getValue(ids[0]).status)
            assertEquals("dead", rows().getValue(ids[1]).status, "validation errors stay dead")

            RequeueDeadOps(env.database, Dispatchers.Unconfined)()
            assertTrue(rows().values.all { it.status == "pending" && it.attempts == 0L })
        }

    @Test
    fun aStaleAnswerAppliesTheWinningRowInTheSameTransaction() =
        runTest {
            val local = env.diary.addWater(DAY, 200)
            val opId = env.outbox().single().op_id
            val winner =
                PullChangeDto(
                    "water_entry",
                    local.id,
                    "op-winner",
                    VytaJson
                        .parseToJsonElement(
                            winnerJson(local.id, 9999999999999),
                        ).jsonObject,
                )
            api.pushHandler =
                { SyncResult.Success(PushResponse(listOf(PushResultDto(opId, "stale", 1L, current = winner)))) }

            pusher.pushAll(USER)

            assertEquals(0, env.outbox().size)
            assertEquals(
                999L,
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .ml,
            )
        }

    @Test
    fun aStaleWinnerDoesNotOverwriteAnotherPendingLocalEditOfTheSameRow() =
        runTest {
            val local = env.diary.addWater(DAY, 200)
            val first = env.outbox().single().op_id
            env.clock.millis += 10
            env.diary.undoLastWater(DAY)
            val tombstoneAt =
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .updated_at
            val winner =
                PullChangeDto(
                    "water_entry",
                    local.id,
                    "op-winner",
                    VytaJson
                        .parseToJsonElement(
                            winnerJson(local.id, tombstoneAt - 5),
                        ).jsonObject,
                )
            api.pushHandler = { ops ->
                SyncResult.Success(
                    PushResponse(
                        ops.map {
                            if (it.opId ==
                                first
                            ) {
                                PushResultDto(it.opId, "stale", 1L, current = winner)
                            } else {
                                result(it.opId, "applied")
                            }
                        },
                    ),
                )
            }

            pusher.pushAll(USER)

            assertEquals(
                tombstoneAt,
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .deleted_at,
            )
        }

    @Test
    fun pushIsRefusedWhenTheSessionOrOwnerNoLongerMatches() =
        runTest {
            enqueue(1)
            val outcome = pusher.pushAll(USER) { false }
            assertEquals(SyncResult.Failure(SyncError.OwnerChanged), outcome)
            assertEquals(0, api.pushes.size)

            assertEquals(SyncResult.Failure(SyncError.OwnerChanged), pusher.pushAll("someone-else"))
            assertEquals(1, env.outbox().size)
        }

    @Test
    fun authAndRateLimitFailuresLeaveTheOutboxUntouched() =
        runTest {
            enqueue(1)
            listOf(SyncError.Unauthorized, SyncError.CursorReset).forEach { error ->
                api.pushHandler = { SyncResult.Failure(error) }
                assertEquals(SyncResult.Failure(error), pusher.pushAll(USER))
            }
            assertEquals(0L, env.outbox().single().attempts)
        }

    @Test
    fun drainsMoreThanOneBatchAndStopsAtTheBatchCapReportingRemaining() =
        runTest {
            enqueue(120)
            val outcome = pusher.pushAll(USER)
            assertEquals(SyncResult.Success(PushStats(120, 0, remaining = false)), outcome)
            assertEquals(listOf(50, 50, 20), api.pushes.map { it.size })
            assertEquals(0, env.outbox().size)

            val capped = OutboxPusher(env.database, api, Dispatchers.Unconfined, maxBatchesPerRun = 2)
            enqueue(120)
            assertEquals(SyncResult.Success(PushStats(100, 0, remaining = true)), capped.pushAll(USER))
            assertEquals(20, env.outbox().size)
        }

    @Test
    fun batchesAreCappedByEncodedSize() =
        runTest {
            val big = "{\"v\":\"" + "x".repeat(60 * 1024) + "\"}"
            enqueue(5, payload = big)
            pusher.pushAll(USER)
            assertTrue(api.pushes.all { batch -> batch.size <= 3 }, "sizes ${api.pushes.map { it.size }}")
            assertEquals(5, api.pushes.sumOf { it.size })
        }

    @Test
    fun corruptPayloadIsParkedAsDeadWithoutBlockingTheRest() =
        runTest {
            val ids = enqueue(2)
            env.database.outboxQueries.insertOp("op-bad", "water_entry", "w9", "upsert", "{not json", 99L)

            pusher.pushAll(USER)

            assertEquals(setOf("op-bad"), rows().keys)
            assertEquals("dead", rows().getValue("op-bad").status)
            assertEquals("bad_payload", rows().getValue("op-bad").last_error)
            assertEquals(ids, api.pushes.single().map { it.opId })
        }

    @Test
    fun deadOpsAreNotSentAgain() =
        runTest {
            enqueue(1)
            env.database.outboxQueries.markDeadWithError("boom", "op-001")
            pusher.pushAll(USER)
            assertEquals(0, api.pushes.size)
        }
}

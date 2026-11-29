@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val USER = "user-1"

/** Only our own problem+json body rejections may dead-letter ops; every other failure keeps them pending. */
class PushFailureRulesTest : DbTest() {
    private val api = ScriptedSyncApi()
    private val pusher get() = OutboxPusher(env.database, api, Dispatchers.Unconfined)

    private fun winnerJson(id: String) =
        """{"id":"$id","date":"2026-03-10","ml":999,"created_at":1,"updated_at":9999999999999}"""

    @BeforeTest
    fun signIn() = runTest { env.guard.onLogin(USER) }

    private fun enqueue(count: Int): List<String> =
        (1..count).map { index ->
            "op-%03d".format(index).also {
                env.database.outboxQueries.insertOp(it, "water_entry", "w$index", "upsert", "{\"k\":1}", index.toLong())
            }
        }

    @Test
    fun everyStatusOutsideTheAllowListKeepsOpsPendingAndMakesOneRequestPerRun() =
        runTest {
            enqueue(5)
            listOf(403, 404, 405, 409, 410, 415, 301, 302, 307).forEach { status ->
                api.pushes.clear()
                // Even a (hostile or proxy) body with a code must not matter: only 400/413/422 may be bisected.
                api.pushHandler = { SyncResult.Failure(mapSyncProblem(status, "validation_error", null)) }
                repeat(25) { pusher.pushAll(USER) }
                assertEquals(25, api.pushes.size, "status $status: exactly one request per run")
            }
            assertTrue(env.outbox().all { it.status == "pending" }, "no op may die")
        }

    @Test
    fun aBodyRejectionWithoutOurProblemBodyIsNotBisected() =
        runTest {
            enqueue(5)
            api.pushHandler = { SyncResult.Failure(mapSyncProblem(422, null, null)) }
            repeat(10) { pusher.pushAll(USER) }
            assertEquals(10, api.pushes.size)
            assertTrue(env.outbox().all { it.status == "pending" })
        }

    @Test
    fun theRequestBudgetBoundsBisectionOfAHostileServer() =
        runTest {
            enqueue(50)
            api.pushHandler = { SyncResult.Failure(SyncError.BodyRejected(422, "validation_error")) }

            val outcome = pusher.pushAll(USER)

            assertTrue(api.pushes.size <= OutboxPusher.MAX_PUSH_BATCHES_PER_RUN, "made ${api.pushes.size} requests")
            assertEquals(true, (outcome as SyncResult.Success).value.remaining)
            assertTrue(env.outbox().any { it.status == "pending" }, "the rest waits for the next run")
        }

    @Test
    fun aRejectedAnswerAppliesTheCurrentServerRowAfterTheOpIsDead() =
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
                            winnerJson(local.id),
                        ).jsonObject,
                )
            api.pushHandler = {
                SyncResult.Success(
                    PushResponse(listOf(PushResultDto(opId, "rejected", code = "validation_error", current = winner))),
                )
            }

            pusher.pushAll(USER)

            assertEquals("dead", env.outbox().single().status)
            assertEquals(
                999L,
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .ml,
            )
        }

    @Test
    fun resultsAreAppliedInTheOrderTheOpsWereSent() =
        runTest {
            val local = env.diary.addWater(DAY, 200)
            env.clock.millis += 10
            env.diary.undoLastWater(DAY)
            val ops = env.outbox()
            val older = """{"id":"${local.id}","date":"2026-03-10","ml":111,"created_at":1,"updated_at":50}"""
            val newer = """{"id":"${local.id}","date":"2026-03-10","ml":222,"created_at":1,"updated_at":60}"""

            fun stale(opId: String, json: String) =
                PushResultDto(
                    opId,
                    "stale",
                    current =
                        PullChangeDto(
                            "water_entry",
                            local.id,
                            "op-w",
                            VytaJson.parseToJsonElement(json).jsonObject,
                        ),
                )
            // Results come back reversed; applying in SENT order means the second op's row is applied last.
            api.pushHandler = { sent ->
                SyncResult.Success(PushResponse(listOf(stale(sent[1].opId, newer), stale(sent[0].opId, older))))
            }

            pusher.pushAll(USER)

            assertEquals(0, env.outbox().size)
            val row =
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
            assertEquals(2, ops.size)
            assertEquals(222L, row.ml, "sent order: the row of op 2 is applied last and wins")
        }
}

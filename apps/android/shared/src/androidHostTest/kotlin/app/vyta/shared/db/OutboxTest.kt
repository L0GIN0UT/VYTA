package app.vyta.shared.db

import app.vyta.shared.diary.DbTest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OutboxTest : DbTest() {
    private val queries get() = env.database.outboxQueries

    @Test
    fun opsAreOrderedBySeqAndStartPendingWithoutAttempts() =
        runTest {
            val oats = food()
            add(oats.id, 10.0)
            val ops = queries.selectPending(100).executeAsList()
            assertEquals(ops.map { it.seq }.sorted(), ops.map { it.seq })
            assertEquals(setOf("pending"), ops.map { it.status }.toSet())
            assertEquals(setOf(0L), ops.map { it.attempts }.toSet())
            assertNull(ops.first().last_error)
            assertEquals(ops.size, ops.map { it.op_id }.toSet().size)
        }

    @Test
    fun failuresCountAttemptsAndDeadOpsAreNotPending() =
        runTest {
            add(food().id, 10.0)
            val op = queries.selectPending(1).executeAsList().single()

            queries.recordFailure("HTTP 500", op.op_id)
            queries.recordFailure("HTTP 502", op.op_id)
            val failed = queries.selectAll(100).executeAsList().first { it.op_id == op.op_id }
            assertEquals(2L, failed.attempts)
            assertEquals("HTTP 502", failed.last_error)

            val pendingBefore = queries.countPending().executeAsOne()
            queries.markDead(op.op_id)
            assertEquals(pendingBefore - 1, queries.countPending().executeAsOne())
            assertEquals(false, queries.selectPending(100).executeAsList().any { it.op_id == op.op_id })
            queries.deleteByOpId(op.op_id)
            assertEquals(false, queries.selectAll(100).executeAsList().any { it.op_id == op.op_id })
        }

    @Test
    fun unknownEntityKindIsRejectedBySchema() {
        assertFailsWith<Exception> { queries.insertOp("op", "bogus", "id", "upsert", "{}", 1) }
    }
}

package app.vyta.shared.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.common.MutableClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.sync.RecordingSyncLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The upgrade step that queues the profile and plans must never fail the app upgrade, and must be retryable. */
class BackfillSafetyTest {
    private val clock = MutableClock()
    private val ids = UuidV7Generator(clock)
    private val logger = RecordingSyncLogger()

    /** A driver whose reads of the profile table fail, like a locked or damaged database would. */
    private class FailingProfileReads(
        private val real: SqlDriver,
    ) : SqlDriver by real {
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            check("FROM user_profile" !in sql) { "database is locked" }
            return real.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    private fun driver(): JdbcSqliteDriver =
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also {
            VytaDatabase.Schema.create(it)
        }

    @Test
    fun aFailureReturnsNormallyLeavesTheMarkerAndLogsOnlyTheClassName() {
        val real = driver()

        backfillProfileOutbox(FailingProfileReads(real), ids, clock, logger)

        assertEquals(
            "1",
            VytaDatabase(
                real,
            ).syncStateQueries.selectState(SyncStateStore.PROFILE_BACKFILL_PENDING).executeAsOneOrNull(),
        )
        assertEquals(listOf("profile backfill failed: IllegalStateException"), logger.messages)
        real.close()
    }

    /** The same trouble also stops the marker write. */
    private class FailingEverything(
        private val real: SqlDriver,
    ) : SqlDriver by real {
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> = error("database is locked")

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> = error("database is locked")
    }

    @Test
    fun evenWhenTheMarkerCannotBeWrittenTheUpgradeStepReturnsAndLogsClassNamesOnly() {
        val real = driver()

        backfillProfileOutbox(FailingEverything(real), ids, clock, logger)

        assertEquals(
            listOf(
                "profile backfill failed: IllegalStateException",
                "profile backfill marker failed: IllegalStateException",
            ),
            logger.messages,
        )
        real.close()
    }

    @Test
    fun aHealthyRunLeavesNoMarkerAndRetryingQueuesTheRowsOnce() {
        val real = driver()
        real.execute(
            null,
            "INSERT INTO user_profile VALUES (1, 'male', 30, '2026-03-10', 180.0, 80.0, 'light', 111)",
            0,
        )

        backfillProfileOutbox(real, ids, clock, logger)
        backfillProfileOutbox(real, ids, clock, logger)

        val db = VytaDatabase(real)
        assertNull(db.syncStateQueries.selectState(SyncStateStore.PROFILE_BACKFILL_PENDING).executeAsOneOrNull())
        assertEquals(1L, db.outboxQueries.countPending().executeAsOne())
        assertTrue(logger.messages.isEmpty())
        real.close()
    }
}

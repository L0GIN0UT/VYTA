package app.vyta.shared

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.clampPendingOutboxPayloads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Structural equality of migrated vs freshly created schemas is enforced by the Gradle task
 * `verifyCommonMainVytaDatabaseMigration`; these tests check data survival and the table list.
 */
class MigrationTest {
    private val expectedTables =
        setOf(
            "app_meta",
            "foods",
            "food_units",
            "favorites",
            "recipes",
            "recipe_items",
            "diary_entries",
            "diary_days",
            "water_entries",
            "meal_slots",
            "outbox",
            "sync_state",
            "user_profile",
            "goal_plans",
        )

    private fun JdbcSqliteDriver.tables(): Set<String> =
        executeQuery(
            null,
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
            { cursor ->
                val names = mutableSetOf<String>()
                while (cursor.next().value) names += cursor.getString(0).orEmpty()
                QueryResult.Value(names)
            },
            0,
        ).value

    private fun JdbcSqliteDriver.indexes(): Set<String> =
        executeQuery(
            null,
            "SELECT name FROM sqlite_master WHERE type = 'index' AND name NOT LIKE 'sqlite_%'",
            { cursor ->
                val names = mutableSetOf<String>()
                while (cursor.next().value) names += cursor.getString(0).orEmpty()
                QueryResult.Value(names)
            },
            0,
        ).value

    @Test
    fun migratingV1KeepsAppMetaDataAndAddsAllTables() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        driver.execute(null, "INSERT INTO app_meta VALUES ('schema', '1')", 0)

        VytaDatabase.Schema.migrate(driver, 1, VytaDatabase.Schema.version)

        assertEquals(expectedTables, driver.tables())
        assertTrue("outbox_entity_idx" in driver.indexes())
        assertEquals("1", VytaDatabase(driver).appMetaQueries.selectValue("schema").executeAsOne())
        driver.close()
    }

    @Test
    fun migratingV2ToV3KeepsOutboxRowsAndAddsTheEntityIndex() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 2)
        assertTrue("outbox_entity_idx" !in driver.indexes())
        VytaDatabase(driver).outboxQueries.insertOp("op-1", "food", "f1", "upsert", "{}", 1L)

        VytaDatabase.Schema.migrate(driver, 2, 3)

        assertTrue("outbox_entity_idx" in driver.indexes())
        assertEquals(1L, VytaDatabase(driver).outboxQueries.countPending().executeAsOne())
        driver.close()
    }

    @Test
    @Suppress("LongMethod")
    fun migrationClampsOutOfRangeValuesAndKeepsRowsOrderAndOutboxStatus() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 2)
        driver.execute(null, "INSERT INTO recipes VALUES ('r-big', 'Огромный', 99999.0, 1, 2, NULL)", 0)
        driver.execute(null, "INSERT INTO recipes VALUES ('r-ok', 'Плов', 500.0, 1, 2, 2)", 0)
        driver.execute(null, "INSERT INTO water_entries VALUES ('w-b', '2026-03-10', 9000, 5, 5, NULL)", 0)
        driver.execute(null, "INSERT INTO water_entries VALUES ('w-a', '2026-03-10', 250, 5, 5, NULL)", 0)
        val old = VytaDatabase(driver).outboxQueries
        old.insertOp("op-1", "water_entry", "w-b", "upsert", "{}", 1L)
        old.insertOp("op-2", "water_entry", "w-a", "upsert", "{}", 2L)
        old.markDead("op-1")

        VytaDatabase.Schema.migrate(driver, 2, 3)

        val db = VytaDatabase(driver)
        assertEquals(
            50000.0,
            db.recipeQueries
                .selectRecipeAnyById("r-big")
                .executeAsOne()
                .cooked_weight_g,
        )
        assertEquals(
            500.0,
            db.recipeQueries
                .selectRecipeAnyById("r-ok")
                .executeAsOne()
                .cooked_weight_g,
        )
        assertEquals(
            2L,
            db.recipeQueries
                .selectRecipeAnyById("r-ok")
                .executeAsOne()
                .deleted_at,
        )
        assertEquals(
            listOf("w-b", "w-a"),
            db.diaryQueries
                .selectWaterByDate("2026-03-10")
                .executeAsList()
                .map { it.id },
        )
        assertEquals(
            5000L,
            db.diaryQueries
                .selectWaterAnyById("w-b")
                .executeAsOne()
                .ml,
        )
        assertEquals(
            listOf("op-1", "op-2"),
            db.outboxQueries
                .selectAll(10)
                .executeAsList()
                .map { it.op_id },
        )
        assertEquals(
            "dead",
            db.outboxQueries
                .selectAll(10)
                .executeAsList()
                .first()
                .status,
        )
        db.outboxQueries.parkWithError("unknown_entity", "op-2")
        assertEquals(
            "parked",
            db.outboxQueries
                .selectAll(10)
                .executeAsList()
                .last()
                .status,
        )
        driver.close()
    }

    @Test
    fun pendingOutboxPayloadsOfClampedRowsAreRewrittenToTheClampedValues() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 2)
        val outbox = VytaDatabase(driver).outboxQueries
        outbox.insertOp(
            "op-recipe",
            "recipe",
            "r1",
            "upsert",
            """{"id":"r1","name":"x","cooked_weight_g":99999.0,"created_at":1,"updated_at":2}""",
            1L,
        )
        outbox.insertOp(
            "op-water",
            "water_entry",
            "w1",
            "upsert",
            """{"id":"w1","date":"2026-03-10","ml":9000,"created_at":1,"updated_at":1}""",
            2L,
        )
        outbox.insertOp(
            "op-fine",
            "water_entry",
            "w2",
            "upsert",
            """{"id":"w2","date":"2026-03-10","ml":250,"created_at":1,"updated_at":1}""",
            3L,
        )

        VytaDatabase.Schema.migrate(driver, 2, 3, AfterVersion(2) { clampPendingOutboxPayloads(it) })

        val payloads =
            VytaDatabase(driver).outboxQueries.selectAll(10).executeAsList().associate {
                it.op_id to
                    it.payload
            }
        assertTrue("\"cooked_weight_g\":50000.0" in payloads.getValue("op-recipe"))
        assertTrue("\"ml\":5000" in payloads.getValue("op-water"))
        assertTrue("\"ml\":250" in payloads.getValue("op-fine"))
        driver.close()
    }

    @Test
    fun migratingV3ToV4AddsProfileAndPlansAndKeepsExistingData() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 3)
        VytaDatabase(driver).outboxQueries.insertOp("op-1", "food", "f1", "upsert", "{}", 1L)
        assertTrue("user_profile" !in driver.tables())

        VytaDatabase.Schema.migrate(driver, 3, 4)

        assertTrue("user_profile" in driver.tables() && "goal_plans" in driver.tables())
        assertEquals(1L, VytaDatabase(driver).outboxQueries.countPending().executeAsOne())
        driver.close()
    }

    @Test
    fun planTablesRejectValuesOutsideTheDomainBounds() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)

        val badProfile =
            "INSERT INTO user_profile VALUES (1, 'male', 17, '2026-03-10', 180.0, 80.0, 'light', 1)"
        val badPlanKcal =
            "INSERT INTO goal_plans VALUES ('p', '2026-03-10', 'cut', -0.5, -0.5, 1.8, 0.8, 1700.0, 2600.0, 999," +
                " 140, 60, 200, 0, NULL, 1, 1)"
        val badTarget =
            "INSERT INTO goal_plans VALUES ('p', '2026-03-10', 'cut', -0.5, -0.5, 1.8, 0.8, 1700.0, 2600.0, 2000," +
                " 140, 60, 200, 0, 20.0, 1, 1)"
        val signMismatch =
            "INSERT INTO goal_plans VALUES ('p', '2026-03-10', 'gain', -0.5, -0.5, 1.8, 0.8, 1700.0, 2600.0, 2000," +
                " 140, 60, 200, 0, NULL, 1, 1)"
        val rateOutOfBounds =
            "INSERT INTO goal_plans VALUES ('p', '2026-03-10', 'cut', -2.0, -2.0, 1.8, 0.8, 1700.0, 2600.0, 2000," +
                " 140, 60, 200, 0, NULL, 1, 1)"
        listOf(badProfile, badPlanKcal, badTarget, signMismatch, rateOutOfBounds).forEach { sql ->
            val rejected = runCatching { driver.execute(null, sql, 0) }.isFailure
            assertTrue(rejected, "expected a CHECK violation for: $sql")
        }
        driver.close()
    }

    @Test
    fun foreignKeysAreOffBecauseReferencesBetweenSyncedRowsAreSoft() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val enabled =
            driver
                .executeQuery(
                    null,
                    "PRAGMA foreign_keys",
                    { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
                    0,
                ).value
        assertEquals(0L, enabled)
        driver.close()
    }

    @Test
    fun freshCreateProducesAllTablesAtCurrentVersion() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        assertEquals(expectedTables, driver.tables())
        assertEquals(4L, VytaDatabase.Schema.version)
        assertTrue("outbox_entity_idx" in driver.indexes())
        driver.close()
    }
}

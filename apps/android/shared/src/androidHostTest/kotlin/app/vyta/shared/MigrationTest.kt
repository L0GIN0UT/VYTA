package app.vyta.shared

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.common.MutableClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.ProfileOutboxBackfill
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
            "pending_lookups",
            "catalog_missing",
            "weight_entries",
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

    private val planRow =
        "('%s', '%s', 'cut', -0.5, -0.5, 1.8, 0.8, 1700.0, 2600.0, %d, 140, 60, 200, 0, NULL, 1, %d)"

    private fun JdbcSqliteDriver.v4WithData(): JdbcSqliteDriver {
        execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(this, 1, 4)
        execute(null, "INSERT INTO user_profile VALUES (1, 'male', 30, '2026-03-10', 180.0, 80.0, 'light', 111)", 0)
        execute(
            null,
            "INSERT INTO goal_plans VALUES " +
                planRow.format("019ab697-e80a-7aa0-8aa0-5f0000000001", "2026-03-01", 2000, 222),
            0,
        )
        execute(
            null,
            "INSERT INTO goal_plans VALUES " +
                planRow.format("019ab697-e80a-7aa0-8aa0-5f0000000002", "2026-03-10", 2100, 333),
            0,
        )
        return this
    }

    private fun migrateWithBackfill(driver: JdbcSqliteDriver, from: Long = 4) {
        val clock = MutableClock()
        VytaDatabase.Schema.migrate(
            driver,
            from,
            5,
            AfterVersion(4) { ProfileOutboxBackfill.queue(it, UuidV7Generator(clock), clock) },
        )
    }

    @Test
    fun migratingV4ToV5KeepsPendingDeadAndParkedOpsInOrderAndAcceptsTheNewEntities() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 4)
        val old = VytaDatabase(driver).outboxQueries
        old.insertOp("op-1", "food", "f1", "upsert", "{}", 1L)
        old.insertOp("op-2", "water_entry", "w1", "upsert", "{}", 2L)
        old.insertOp("op-3", "meal_slot", "lunch", "upsert", "{}", 3L)
        old.markDeadWithError("validation_error", "op-2")
        old.parkWithError("unknown_entity", "op-3")
        old.recordFailure("boom", "op-1")

        VytaDatabase.Schema.migrate(driver, 4, 5)

        val db = VytaDatabase(driver).outboxQueries
        val rows = db.selectAll(10).executeAsList()
        assertEquals(listOf("op-1", "op-2", "op-3"), rows.map { it.op_id })
        assertEquals(listOf("pending", "dead", "parked"), rows.map { it.status })
        assertEquals("validation_error", rows[1].last_error)
        assertEquals(1L, rows[0].attempts)
        db.insertOp("op-4", "profile", "self", "upsert", "{}", 4L)
        db.insertOp("op-5", "goal_plan", "2026-03-10", "upsert", "{}", 5L)
        assertTrue(runCatching { db.insertOp("op-6", "nope", "x", "upsert", "{}", 6L) }.isFailure)
        assertTrue("outbox_entity_idx" in driver.indexes())
        assertEquals(
            5L,
            db
                .selectAll(10)
                .executeAsList()
                .last()
                .seq,
        )
        driver.close()
    }

    @Test
    fun theBackfillQueuesTheProfileFirstThenEachPlanWithItsStoredUpdatedAt() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).v4WithData()

        migrateWithBackfill(driver)

        val ops = VytaDatabase(driver).outboxQueries.selectAll(10).executeAsList()
        assertEquals(listOf("profile", "goal_plan", "goal_plan"), ops.map { it.entity })
        assertEquals(listOf("self", "2026-03-01", "2026-03-10"), ops.map { it.entity_id })
        assertTrue(ops.all { it.op_type == "upsert" && it.status == "pending" })
        assertTrue("\"updated_at\":111" in ops[0].payload && "\"weight_kg\":80.0" in ops[0].payload)
        assertTrue("\"updated_at\":222" in ops[1].payload && "\"below_floor_confirmed\":false" in ops[1].payload)
        assertTrue("target_weight_kg" !in ops[1].payload)
        driver.close()
    }

    @Test
    fun theBackfillIsIdempotent() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).v4WithData()
        migrateWithBackfill(driver)
        val clock = MutableClock()

        val again = ProfileOutboxBackfill.queue(driver, UuidV7Generator(clock), clock)

        assertEquals(0, again.queued)
        assertEquals(3L, VytaDatabase(driver).outboxQueries.countPending().executeAsOne())
        driver.close()
    }

    @Test
    fun theBackfillSkipsAndCountsRowsThatTheServerBoundsWouldRefuse() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).v4WithData()
        // Passes the local CHECKs (>= 1000) but not the shared cap of 13500.
        driver.execute(
            null,
            "INSERT INTO goal_plans VALUES " +
                planRow.format("019ab697-e80a-7aa0-8aa0-5f0000000003", "2026-04-01", 20000, 444),
            0,
        )

        val clock = MutableClock()
        VytaDatabase.Schema.migrate(driver, 4, 5)
        val result = ProfileOutboxBackfill.queue(driver, UuidV7Generator(clock), clock)

        assertEquals(3, result.queued)
        assertEquals(1, result.skipped)
        val ids =
            VytaDatabase(driver)
                .outboxQueries
                .selectAll(10)
                .executeAsList()
                .map { it.entity_id }
        assertTrue("2026-04-01" !in ids)
        driver.close()
    }

    @Test
    fun theBackfillOnAnEmptyDatabaseDoesNothing() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 4)

        migrateWithBackfill(driver)

        assertEquals(0L, VytaDatabase(driver).outboxQueries.countPending().executeAsOne())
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

    private fun JdbcSqliteDriver.v5Food(
        id: String,
        gtin: String?,
        source: String,
        status: String,
        by: String?,
    ) = execute(
        null,
        "INSERT INTO foods VALUES ('$id', ${gtin?.let { "'$it'" }}, 'f', NULL, 'f', 100, 5, 3, 15, NULL, NULL, " +
            "NULL, '$source', '$status', ${by?.let { "'$it'" }}, 1, 1, NULL)",
        0,
    )

    @Test
    fun migratingV5ToV6AppliesPolicyAWithoutTouchingOtherRowsAndBackfillsGtin14() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 5)
        driver.v5Food("u-pending", "4607001234565", "user", "pending", "me")
        driver.v5Food("u-approved", "036000291452", "user", "approved", "me")
        driver.v5Food("u-rejected", null, "user", "rejected", "me")
        driver.v5Food("u-hidden", "12345", "user", "hidden", "me")
        driver.v5Food("o-approved", "96385074", "off", "approved", null)
        driver.v5Food("a-pending", "abc4607001234", "admin", "pending", null)
        driver.execute(null, "INSERT INTO food_units VALUES ('unit-1', 'u-pending', 'шт', 55.0, 1, NULL)", 0)

        VytaDatabase.Schema.migrate(driver, 5, VytaDatabase.Schema.version)

        val foods = VytaDatabase(driver).foodQueries

        fun row(id: String) = foods.selectFoodAnyById(id).executeAsOne()
        assertEquals("private", row("u-pending").status)
        assertEquals(0L, row("u-pending").share_requested)
        listOf("u-approved" to "approved", "u-rejected" to "rejected", "u-hidden" to "hidden").forEach { (id, status) ->
            assertEquals(status, row(id).status)
            assertEquals(1L, row(id).share_requested)
        }
        assertEquals("pending", row("a-pending").status) // quarantined catalog rows are not user foods
        assertEquals(0L, row("a-pending").share_requested)
        assertEquals("local", row("o-approved").origin)
        assertEquals(null, row("o-approved").cached_at)
        assertEquals("04607001234565", row("u-pending").gtin14)
        assertEquals("00036000291452", row("u-approved").gtin14)
        assertEquals("00000096385074", row("o-approved").gtin14)
        assertEquals(null, row("u-hidden").gtin14) // 5 digits is no GTIN
        assertEquals(null, row("a-pending").gtin14)
        assertEquals(null, row("u-rejected").gtin14)
        assertEquals(1, foods.selectUnitsByFood("u-pending").executeAsList().size)
        assertEquals(0L, VytaDatabase(driver).pendingLookupQueries.countPendingLookups().executeAsOne())
        driver.close()
    }

    @Test
    fun migratingV6ToV7KeepsFoodsAndAcceptsTheReferenceSource() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 6)
        val insert =
            "INSERT INTO foods (id, name, search_key, kcal, protein, fat, carbs, source, status, created_at, " +
                "updated_at, origin, cached_at, gtin14) VALUES ('%s', 'f', 'f', 1, 0, 0, 0, '%s', 'approved', 1, 1, " +
                "'catalog', 5, '04607001234565')"
        val refusedBefore = runCatching { driver.execute(null, insert.format("r", "reference"), 0) }.isFailure
        assertTrue(refusedBefore, "schema 6 does not know the reference source")
        driver.execute(null, insert.format("o", "off"), 0)
        driver.execute(null, "INSERT INTO food_units VALUES ('unit-1', 'o', 'шт', 55.0, 1, NULL)", 0)

        VytaDatabase.Schema.migrate(driver, 6, 7)

        driver.execute(null, insert.format("r", "reference"), 0)
        val foods = VytaDatabase(driver).foodQueries
        assertEquals("off", foods.selectFoodAnyById("o").executeAsOne().source)
        assertEquals("04607001234565", foods.selectFoodAnyById("o").executeAsOne().gtin14)
        assertEquals("reference", foods.selectFoodAnyById("r").executeAsOne().source)
        assertEquals(null, foods.selectFoodAnyById("o").executeAsOne().median_count)
        assertEquals(1, foods.selectUnitsByFood("o").executeAsList().size)
        assertTrue("foods_gtin14_idx" in driver.indexes() && "foods_gtin_idx" in driver.indexes())
        driver.close()
    }

    @Test
    fun theCatalogCacheCheckTiesOriginToCachedAt() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        val insert =
            "INSERT INTO foods (id, name, search_key, kcal, protein, fat, carbs, source, status, created_at, " +
                "updated_at, origin, cached_at) VALUES ('x', 'f', 'f', 1, 0, 0, 0, 'off', 'approved', 1, 1, %s)"
        for (bad in listOf("'catalog', NULL", "'local', 5")) {
            val failed = runCatching { driver.execute(null, insert.format(bad), 0) }.isFailure
            assertTrue(failed, "$bad must violate the cache CHECK")
        }
        driver.execute(null, insert.format("'catalog', 5"), 0)
        driver.close()
    }

    @Test
    fun migratingV6ToV7KeepsTheOutboxAndAddsWeightEntries() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, 6)
        val old = VytaDatabase(driver).outboxQueries
        old.insertOp("op-1", "food", "f1", "upsert", "{}", 1L)
        old.insertOp("op-2", "goal_plan", "2026-03-10", "upsert", "{}", 2L)
        old.markDeadWithError("validation_error", "op-2")
        old.recordFailure("boom", "op-1")

        VytaDatabase.Schema.migrate(driver, 6, 7)

        val db = VytaDatabase(driver)
        val rows = db.outboxQueries.selectAll(10).executeAsList()
        assertEquals(listOf("op-1", "op-2"), rows.map { it.op_id })
        assertEquals(listOf("pending", "dead"), rows.map { it.status })
        assertEquals(1L, rows[0].attempts)
        db.outboxQueries.insertOp("op-3", "weight_entry", "2026-03-10", "upsert", "{}", 3L)
        assertTrue(runCatching { db.outboxQueries.insertOp("op-4", "nope", "x", "upsert", "{}", 4L) }.isFailure)
        assertTrue("outbox_entity_idx" in driver.indexes())
        assertEquals(emptyList(), db.weightQueries.selectLive().executeAsList())
        driver.close()
    }

    @Test
    fun afterTheFullMigrationChainTheOutboxAcceptsEveryEntityOfTheCode() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        VytaDatabase.Schema.migrate(driver, 1, VytaDatabase.Schema.version)
        val outbox = VytaDatabase(driver).outboxQueries

        OutboxEntity.entries.forEachIndexed { i, entity ->
            outbox.insertOp("op-$i", entity.dbValue, "id-$i", "upsert", "{}", i.toLong())
        }

        assertEquals(OutboxEntity.entries.size, outbox.selectAll(100).executeAsList().size)
        driver.close()
    }

    @Test
    fun weightEntriesRejectValuesOutsideTheBounds() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        val insert = "INSERT INTO weight_entries VALUES (%s)"
        val bad =
            listOf(
                "'2026-03-10', 29.9, 1, 1, NULL",
                "'2026-03-10', 300.1, 1, 1, NULL",
                "'10.03.2026', 80, 1, 1, NULL",
                "'2026-03-10', 80, 2, 1, NULL",
                "'2026-03-10', 80, 1, 2, 1",
            )
        bad.forEach { assertTrue(runCatching { driver.execute(null, insert.format(it), 0) }.isFailure, it) }
        driver.execute(null, insert.format("'2026-03-10', 80, 1, 2, 2"), 0)
        driver.close()
    }

    @Test
    fun freshCreateProducesAllTablesAtCurrentVersion() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        assertEquals(expectedTables, driver.tables())
        assertEquals(7L, VytaDatabase.Schema.version)
        assertTrue("outbox_entity_idx" in driver.indexes())
        driver.close()
    }
}

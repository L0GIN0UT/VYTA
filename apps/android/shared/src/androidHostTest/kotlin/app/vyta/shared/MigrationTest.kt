package app.vyta.shared

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.db.VytaDatabase
import kotlin.test.Test
import kotlin.test.assertEquals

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

    @Test
    fun migratingV1KeepsAppMetaDataAndAddsAllTables() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)", 0)
        driver.execute(null, "INSERT INTO app_meta VALUES ('schema', '1')", 0)

        VytaDatabase.Schema.migrate(driver, 1, VytaDatabase.Schema.version)

        assertEquals(expectedTables, driver.tables())
        assertEquals("1", VytaDatabase(driver).appMetaQueries.selectValue("schema").executeAsOne())
        driver.close()
    }

    @Test
    fun freshCreateProducesAllTablesAtCurrentVersion() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        assertEquals(expectedTables, driver.tables())
        assertEquals(2L, VytaDatabase.Schema.version)
        driver.close()
    }
}

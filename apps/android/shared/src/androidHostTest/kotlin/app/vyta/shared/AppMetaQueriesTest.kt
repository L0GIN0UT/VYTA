package app.vyta.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.db.VytaDatabase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppMetaQueriesTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: VytaDatabase

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VytaDatabase.Schema.create(driver)
        database = VytaDatabase(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun selectReturnsNullForMissingKey() {
        assertNull(database.appMetaQueries.selectValue("missing").executeAsOneOrNull())
    }

    @Test
    fun upsertInsertsThenOverwrites() {
        database.appMetaQueries.upsert("schema", "1")
        assertEquals("1", database.appMetaQueries.selectValue("schema").executeAsOne())

        database.appMetaQueries.upsert("schema", "2")
        assertEquals("2", database.appMetaQueries.selectValue("schema").executeAsOne())
    }
}

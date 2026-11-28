package app.vyta.shared.diary

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.db.Outbox
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.food.SqlDelightFoodRepository
import app.vyta.shared.food.SqlDelightRecipeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.TimeZone
import kotlin.random.Random

private const val MAX_OPS = 1000L

class MutableClock(
    var millis: Long = START_MILLIS,
) : AppClock {
    override fun nowMillis(): Long = millis

    override fun timeZone(): TimeZone = TimeZone.UTC

    companion object {
        /** 2026-03-10T12:00:00Z */
        const val START_MILLIS = 1_773_144_000_000L
    }
}

/** In-memory database wired exactly like production, with a controllable clock and seeded ids. */
class TestEnv {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { VytaDatabase.Schema.create(it) }
    val database = VytaDatabase(driver)
    val clock = MutableClock()
    val ids = UuidV7Generator(clock, Random(42))
    private val outboxWriter = OutboxWriter(database.outboxQueries, ids, clock)
    private val dispatcher = Dispatchers.Unconfined

    val foods = SqlDelightFoodRepository(database, outboxWriter, clock, dispatcher)
    val recipes = SqlDelightRecipeRepository(database, outboxWriter, clock, dispatcher)
    val diary = SqlDelightDiaryRepository(database, outboxWriter, clock, dispatcher)
    val slots = SqlDelightMealSlotRepository(database, outboxWriter, ids, clock, dispatcher)

    fun outbox(): List<Outbox> = database.outboxQueries.selectPending(MAX_OPS).executeAsList()

    /** Raw `deleted_at` of an entry row, including tombstoned ones. */
    fun deletedAt(entryId: String): Long? =
        driver
            .executeQuery(
                null,
                "SELECT deleted_at FROM diary_entries WHERE id = ?",
                { cursor ->
                    QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null)
                },
                1,
            ) { bindString(0, entryId) }
            .value

    fun close() = driver.close()
}

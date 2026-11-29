package app.vyta.shared.diary

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.MutableClock
import app.vyta.shared.common.UuidV7Generator
import app.vyta.shared.db.Outbox
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.SqlDelightLocalDataGuard
import app.vyta.shared.db.SqlDelightSyncStateStore
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.food.ComputeRecipePer100
import app.vyta.shared.food.Food
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.SqlDelightFoodRepository
import app.vyta.shared.food.SqlDelightRecipeRepository
import app.vyta.shared.food.UnitInput
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SqlDelightProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.fail

private const val MAX_OPS = 1000L

/** In-memory database wired exactly like production, with a controllable clock and real UUIDv7 ids. */
class TestEnv {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { VytaDatabase.Schema.create(it) }
    val database = VytaDatabase(driver)
    val clock = MutableClock()
    val ids = UuidV7Generator(clock)
    private val outboxWriter = OutboxWriter(database.outboxQueries, ids, clock)
    private val dispatcher = Dispatchers.Unconfined

    val foods = SqlDelightFoodRepository(database, outboxWriter, clock, dispatcher)
    val recipes = SqlDelightRecipeRepository(database, outboxWriter, clock, dispatcher)
    val diary = SqlDelightDiaryRepository(database, outboxWriter, ids, clock, dispatcher)
    val slots = SqlDelightMealSlotRepository(database, outboxWriter, ids, clock, dispatcher)
    val guard = SqlDelightLocalDataGuard(database, dispatcher, driver)
    val profiles = SqlDelightProfileRepository(database, outboxWriter, dispatcher)
    val savePlan = SavePlan(profiles, clock, ids)
    val syncState = SqlDelightSyncStateStore(database, dispatcher)
    val gate = MealSlotEditGate(guard, syncState)

    val computeRecipePer100 = ComputeRecipePer100(foods)
    val saveFood = SaveManualFood(foods, guard, ids, clock)
    val addEntry = AddDiaryEntry(diary, foods, recipes, slots, computeRecipePer100, ids, clock)
    val updateEntry = UpdateDiaryEntry(diary, foods, slots, clock)
    val copy = CopyDiaryEntries(diary, slots, ids, clock)

    fun outbox(): List<Outbox> = database.outboxQueries.selectAll(MAX_OPS).executeAsList()

    /** Raw `deleted_at` of an entry row, including tombstoned ones. */
    fun deletedAt(entryId: String): Long? =
        driver
            .executeQuery(
                null,
                "SELECT deleted_at FROM diary_entries WHERE id = ?",
                { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
                1,
            ) { bindString(0, entryId) }
            .value

    fun close() = driver.close()
}

fun <T> DomainResult<T>.successOrFail(): T =
    when (this) {
        is DomainResult.Success -> value
        is DomainResult.Failure -> fail("expected success but was $error")
    }

/** Base class: fresh database with seeded meal slots for every test. */
abstract class DbTest {
    protected val env = TestEnv()

    @BeforeTest
    fun seedSlots() = runTest { env.slots.ensureDefaults() }

    @AfterTest
    fun closeDatabase() = env.close()

    protected suspend fun food(
        name: String = "Овсянка",
        per100: Nutrients = Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0),
        units: List<UnitInput> = emptyList(),
    ): Food = env.saveFood(ManualFoodInput(name = name, per100 = per100, units = units)).successOrFail().food

    protected suspend fun add(
        foodId: String,
        grams: Double,
        date: LocalDate = DAY,
        slot: String = MealSlotKeys.BREAKFAST,
    ): DiaryEntry =
        env.addEntry(AddEntryRequest(date, slot, EntryTarget.OfFood(foodId), Portion.Grams(grams))).successOrFail()

    protected fun outboxOf(entity: String) = env.outbox().filter { it.entity == entity }

    companion object {
        val DAY = LocalDate(2026, 3, 10)
        val YESTERDAY = LocalDate(2026, 3, 9)
    }
}

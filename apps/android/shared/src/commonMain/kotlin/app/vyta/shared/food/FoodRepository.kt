package app.vyta.shared.food

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.Food_units
import app.vyta.shared.db.Foods
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

interface FoodRepository {
    /** Inserts or updates [food] and replaces its household units with [units], in one transaction with the outbox. */
    suspend fun save(food: Food, units: List<FoodUnit>)

    suspend fun get(id: String): Food?

    suspend fun units(foodId: String): List<FoodUnit>

    suspend fun unit(unitId: String): FoodUnit?

    /** Case-insensitive (incl. Cyrillic) substring search over name and brand. */
    fun observeSearch(query: String, limit: Int = DEFAULT_SEARCH_LIMIT): Flow<List<Food>>

    /** Foods most recently used in the diary first. */
    fun observeRecent(limit: Int = DEFAULT_RECENT_LIMIT): Flow<List<Food>>

    fun observeFavoriteIds(): Flow<Set<String>>

    /** Flips the favorite flag; returns the new state. */
    suspend fun toggleFavorite(foodId: String): Boolean

    companion object {
        const val DEFAULT_SEARCH_LIMIT = 50
        const val DEFAULT_RECENT_LIMIT = 20
    }
}

@Serializable
internal data class FoodPayload(
    val id: String,
    val gtin: String? = null,
    val name: String,
    val brand: String? = null,
    val per100: Nutrients,
    val source: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
internal data class FoodUnitPayload(
    val id: String,
    val foodId: String,
    val name: String,
    val grams: Double,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Serializable
internal data class FavoritePayload(
    val foodId: String,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

class SqlDelightFoodRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : FoodRepository {
    private val queries get() = database.foodQueries

    override suspend fun save(food: Food, units: List<FoodUnit>) {
        withContext(dispatcher) {
            database.transaction {
                queries.upsertFood(food.toRow())
                outbox.enqueue(OutboxEntity.FOOD, food.id, OutboxOp.UPSERT, FoodPayload.serializer(), food.toPayload())
                saveUnits(food.id, units)
            }
        }
    }

    private fun saveUnits(foodId: String, units: List<FoodUnit>) {
        val now = clock.nowMillis()
        val keep = units.map { it.id }.toSet()
        queries
            .selectAllUnitsByFood(foodId)
            .executeAsList()
            .filter { it.id !in keep && it.deleted_at == null }
            .forEach { stale ->
                queries.upsertUnit(stale.copy(updated_at = now, deleted_at = now))
                enqueueUnit(stale.id, stale.food_id, stale.name, stale.grams, now, now)
            }
        units.forEach { unit ->
            queries.upsertUnit(Food_units(unit.id, unit.foodId, unit.name, unit.grams, now, null))
            enqueueUnit(unit.id, unit.foodId, unit.name, unit.grams, now, null)
        }
    }

    @Suppress("LongParameterList")
    private fun enqueueUnit(
        id: String,
        foodId: String,
        name: String,
        grams: Double,
        updatedAt: Long,
        deletedAt: Long?,
    ) {
        outbox.enqueue(
            OutboxEntity.FOOD_UNIT,
            id,
            if (deletedAt == null) OutboxOp.UPSERT else OutboxOp.DELETE,
            FoodUnitPayload.serializer(),
            FoodUnitPayload(id, foodId, name, grams, updatedAt, deletedAt),
        )
    }

    override suspend fun get(id: String): Food? =
        withContext(dispatcher) { queries.selectFoodById(id).executeAsOneOrNull()?.toDomain() }

    override suspend fun units(foodId: String): List<FoodUnit> =
        withContext(dispatcher) { queries.selectUnitsByFood(foodId).executeAsList().map { it.toDomain() } }

    override suspend fun unit(unitId: String): FoodUnit? =
        withContext(dispatcher) { queries.selectUnitById(unitId).executeAsOneOrNull()?.toDomain() }

    override fun observeSearch(query: String, limit: Int): Flow<List<Food>> =
        queries
            .searchFoods(query.trim().lowercase(), limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeRecent(limit: Int): Flow<List<Food>> =
        database.diaryQueries
            .selectRecentFoods(limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeFavoriteIds(): Flow<Set<String>> =
        queries
            .selectFavoriteIds()
            .asFlow()
            .mapToList(dispatcher)
            .map { it.toSet() }

    override suspend fun toggleFavorite(foodId: String): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val now = clock.nowMillis()
                val existing = queries.selectFavorite(foodId).executeAsOneOrNull()
                val wasFavorite = existing != null && existing.deleted_at == null
                val deletedAt = if (wasFavorite) now else null
                queries.upsertFavorite(
                    app.vyta.shared.db
                        .Favorites(foodId, now, deletedAt),
                )
                outbox.enqueue(
                    OutboxEntity.FAVORITE,
                    foodId,
                    if (wasFavorite) OutboxOp.DELETE else OutboxOp.UPSERT,
                    FavoritePayload.serializer(),
                    FavoritePayload(foodId, now, deletedAt),
                )
                !wasFavorite
            }
        }
}

private fun Food.toRow() =
    Foods(
        id = id,
        gtin = gtin,
        name = name,
        brand = brand,
        search_key = listOfNotNull(name, brand).joinToString(" ").lowercase(),
        kcal = per100.kcal,
        protein = per100.protein,
        fat = per100.fat,
        carbs = per100.carbs,
        fiber = per100.fiber,
        sugar = per100.sugar,
        salt = per100.salt,
        source = source.dbValue,
        status = status.dbValue,
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = null,
    )

private fun Food.toPayload() =
    FoodPayload(id, gtin, name, brand, per100, source.dbValue, status.dbValue, createdAt, updatedAt)

private fun Foods.toDomain() =
    Food(
        id = id,
        gtin = gtin,
        name = name,
        brand = brand,
        per100 = Nutrients(kcal, protein, fat, carbs, fiber, sugar, salt),
        source = FoodSource.fromDb(source),
        status = FoodStatus.fromDb(status),
        createdAt = created_at,
        updatedAt = updated_at,
    )

private fun Food_units.toDomain() = FoodUnit(id, food_id, name, grams)

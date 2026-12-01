package app.vyta.shared.catalog

import app.vyta.shared.barcode.Gtin
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.Food_units
import app.vyta.shared.db.Foods
import app.vyta.shared.db.OWNER_KEY
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.food.Food
import app.vyta.shared.food.FoodOrigin
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.normalizeSearchText
import app.vyta.shared.food.toDomain
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Local copies of shared catalog foods (origin `catalog`). They are read-only for the user: never adopted, never queued
 * in the outbox, never edited in place (editing makes a user copy), and a food the user owns is never replaced by one.
 */
interface CatalogRepository {
    /** The user's own food with this code (any GTIN form), newest first. */
    suspend fun ownByGtin14(gtin14: String): Food?

    suspend fun cachedByGtin14(gtin14: String): Food?

    /**
     * Stores or refreshes the cached copy together with its household units. A row of the user's own (local) food
     * with the same id is kept untouched and returned instead. Returns null, storing nothing, for a food the caller
     * owns (own foods arrive by sync only) and when the signed-in owner is no longer [ownerAtStart]: the answer then
     * belongs to a request of someone else's session.
     */
    suspend fun cache(
        food: CatalogFoodDto,
        etag: String?,
        ownerAtStart: String?,
    ): Food?

    /** The catalog no longer has [foodId]: drop the copy, or hide it from lookup and search if still referenced. */
    suspend fun retire(foodId: String)

    /** The catalog did not return these referenced foods: not asked for again before [untilMillis]. */
    suspend fun markMissing(foodIds: List<String>, untilMillis: Long)

    /** Marks a cached food as just confirmed (a `304` answer). */
    suspend fun touch(foodId: String)

    /** Ids referenced by diary entries and recipe items with no local food row, at most [limit]. */
    suspend fun missingReferencedFoodIds(limit: Int): List<String>

    /** Drops cached foods cached before [olderThanMillis] that nothing references; returns how many are left. */
    suspend fun prune(olderThanMillis: Long): Long
}

class SqlDelightCatalogRepository(
    private val database: VytaDatabase,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : CatalogRepository {
    private val queries get() = database.foodQueries

    override suspend fun ownByGtin14(gtin14: String): Food? =
        withContext(dispatcher) { queries.selectOwnByGtin14(gtin14).executeAsOneOrNull()?.toDomain() }

    override suspend fun cachedByGtin14(gtin14: String): Food? =
        withContext(dispatcher) { queries.selectCatalogByGtin14(gtin14).executeAsOneOrNull()?.toDomain() }

    override suspend fun cache(
        food: CatalogFoodDto,
        etag: String?,
        ownerAtStart: String?,
    ): Food? =
        withContext(dispatcher) {
            database.transactionWithResult {
                val existing = queries.selectFoodAnyById(food.id).executeAsOneOrNull()
                val owner = database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull()
                if (food.owned || owner != ownerAtStart) {
                    null
                } else if (existing != null && FoodOrigin.fromDb(existing.origin) == FoodOrigin.LOCAL) {
                    existing.toDomain()
                } else {
                    val row = food.toCachedRow(clock.nowMillis(), etag)
                    queries.upsertFood(row)
                    queries.deleteUnitsOfFood(food.id)
                    food.units.forEach { unit ->
                        queries.upsertUnit(Food_units(unit.id, food.id, unit.name, unit.grams, food.updatedAt, null))
                    }
                    database.pendingLookupQueries.forgetCatalogMissing(food.id)
                    row.toDomain()
                }
            }
        }

    override suspend fun retire(foodId: String) {
        withContext(dispatcher) {
            database.transaction {
                if (queries.isCatalogFoodReferenced(foodId).executeAsOne()) {
                    queries.hideCatalogFood(foodId)
                } else {
                    queries.deleteUnitsOfFood(foodId)
                    queries.deleteCatalogFood(foodId)
                }
            }
        }
    }

    override suspend fun markMissing(foodIds: List<String>, untilMillis: Long) {
        withContext(dispatcher) {
            database.transaction {
                foodIds.forEach { database.pendingLookupQueries.markCatalogMissing(it, untilMillis) }
            }
        }
    }

    override suspend fun touch(foodId: String) {
        withContext(dispatcher) { queries.touchCatalogFood(clock.nowMillis(), foodId) }
    }

    override suspend fun missingReferencedFoodIds(limit: Int): List<String> =
        withContext(
            dispatcher,
        ) { queries.selectMissingReferencedFoodIds(clock.nowMillis(), limit.toLong()).executeAsList() }

    override suspend fun prune(olderThanMillis: Long): Long =
        withContext(dispatcher) {
            database.transactionWithResult {
                queries.deleteUnitsOfPrunedCache(olderThanMillis)
                queries.pruneCatalogCache(olderThanMillis)
                queries.countCatalogFoods().executeAsOne()
            }
        }
}

private fun CatalogFoodDto.toCachedRow(now: Long, etag: String?): Foods {
    val code = Gtin.gtin14OrNull(gtin)
    return Foods(
        id = id,
        gtin = gtin,
        name = name,
        brand = brand,
        search_key = normalizeSearchText(listOfNotNull(name, brand).joinToString(" ")),
        kcal = per100.kcal,
        protein = per100.protein,
        fat = per100.fat,
        carbs = per100.carbs,
        fiber = per100.fiber,
        sugar = per100.sugar,
        salt = per100.salt,
        source = FoodSource.fromDb(source).dbValue,
        status = FoodStatus.fromDb(status).dbValue,
        created_by = null,
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = null,
        share_requested = 0L,
        origin = FoodOrigin.CATALOG.dbValue,
        cached_at = now,
        catalog_etag = etag,
        median_count = medianCount?.toLong(),
        gtin14 = code,
    )
}

package app.vyta.shared.food

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import app.vyta.shared.barcode.Gtin
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.Favorites
import app.vyta.shared.db.Food_units
import app.vyta.shared.db.Foods
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.opFor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Suppress("TooManyFunctions") // one small operation each
interface FoodRepository {
    /**
     * Inserts or updates [food] and replaces its household units with [units], in one transaction with the
     * outbox. Unchanged rows are neither rewritten nor enqueued; `updated_at` is strictly increasing per row;
     * a tombstoned unit id is never revived.
     */
    suspend fun save(food: Food, units: List<FoodUnit>)

    /**
     * Offers a rejected [food] again: the request flag is withdrawn and raised in one transaction, so both changes
     * reach the server in order (it only reviews a food on a new request). [food] already holds the final state.
     */
    suspend fun resubmit(food: Food)

    suspend fun get(id: String): Food?

    suspend fun units(foodId: String): List<FoodUnit>

    suspend fun unit(unitId: String): FoodUnit?

    /**
     * Case-insensitive (incl. Cyrillic, ё = е) substring search over name and brand; wildcards are literal.
     * Foods that start with the query come first, then by name; hidden and rejected foods are never returned (the
     * filter runs before the limit, so they cannot push real matches out of the list).
     */
    fun observeSearch(query: String, limit: Int = DEFAULT_SEARCH_LIMIT): Flow<List<Food>>

    /** Foods most recently used in the diary first. */
    fun observeRecent(limit: Int = DEFAULT_RECENT_LIMIT): Flow<List<Food>>

    fun observeFavoriteIds(): Flow<Set<String>>

    /** True while changes of the food wait in the outbox (they are sent when the network allows). */
    fun observeHasUnsentChanges(foodId: String): Flow<Boolean>

    /** Favorite foods ordered by name; a favorite whose food is gone is skipped. */
    fun observeFavorites(): Flow<List<Food>>

    /**
     * Flips the favorite flag; returns the new state. Favorites are a set keyed by food id, so unlike
     * other entities a tombstone may be revived by favoriting again (last write wins).
     */
    suspend fun toggleFavorite(foodId: String): Boolean

    companion object {
        const val DEFAULT_SEARCH_LIMIT = 50
        const val DEFAULT_RECENT_LIMIT = 20
    }
}

/** Lowercase, ё -> е; applied to both the stored `search_key` and the user's query. */
fun normalizeSearchText(text: String): String = text.trim().lowercase().replace('ё', 'е')

/** `^` is the LIKE escape character (a backslash is mangled by the SQLDelight parser). */
private fun escapeLike(text: String): String = text.replace("^", "^^").replace("%", "^%").replace("_", "^_")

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
    /**
     * Sent only by a save that changed it (true or false); absent otherwise, which the server reads as "keep the stored
     * flag". An edit made from an older state therefore cannot silently undo a withdrawal done on another phone.
     * A pulled row always carries the stored value.
     */
    val shareRequested: Boolean? = null,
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

@Suppress("TooManyFunctions") // one SQL-backed class implements the whole interface by design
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
                writeFood(food)
                writeUnits(food.id, units)
            }
        }
    }

    override suspend fun resubmit(food: Food) {
        withContext(dispatcher) {
            database.transaction {
                writeFood(food.copy(status = FoodStatus.PRIVATE, shareRequested = false))
                writeFood(food)
            }
        }
    }

    private fun writeFood(food: Food) {
        require(food.origin == FoodOrigin.LOCAL) { "cached catalog foods are never saved through the outbox path" }
        val existing = queries.selectFoodAnyById(food.id).executeAsOneOrNull()
        val row = food.toRow()
        val unchanged = existing != null && existing.copy(updated_at = row.updated_at) == row
        val sticky = existing?.deleted_at != null
        if (!unchanged && !sticky) {
            val written =
                row.copy(
                    updated_at = nextUpdatedAt(maxOf(clock.nowMillis(), row.updated_at), existing?.updated_at),
                )
            queries.upsertFood(written)
            // The flag goes out only when this save changed it.
            val sendShare =
                if (existing ==
                    null
                ) {
                    written.share_requested != 0L
                } else {
                    existing.share_requested != written.share_requested
                }
            outbox.enqueue(
                OutboxEntity.FOOD,
                food.id,
                OutboxOp.UPSERT,
                FoodPayload.serializer(),
                written.toPayload(sendShare = sendShare),
            )
        }
    }

    private fun writeUnits(foodId: String, units: List<FoodUnit>) {
        val now = clock.nowMillis()
        val keep = units.map { it.id }.toSet()
        queries
            .selectAllUnitsByFood(foodId)
            .executeAsList()
            .filter { it.id !in keep && it.deleted_at == null }
            .forEach { stale ->
                val at = nextUpdatedAt(now, stale.updated_at)
                writeUnit(stale.copy(updated_at = at, deleted_at = at))
            }
        units.forEach { unit ->
            val existing = queries.selectUnitAnyById(unit.id).executeAsOneOrNull()
            val row = Food_units(unit.id, unit.foodId, unit.name, unit.grams, now, null)
            val sticky = existing?.deleted_at != null
            val unchanged = existing != null && existing.copy(updated_at = now) == row
            if (!sticky && !unchanged) writeUnit(row.copy(updated_at = nextUpdatedAt(now, existing?.updated_at)))
        }
    }

    private fun writeUnit(row: Food_units) {
        queries.upsertUnit(row)
        outbox.enqueue(
            OutboxEntity.FOOD_UNIT,
            row.id,
            opFor(row.deleted_at),
            FoodUnitPayload.serializer(),
            FoodUnitPayload(row.id, row.food_id, row.name, row.grams, row.updated_at, row.deleted_at),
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
            .searchFoods(escapeLike(normalizeSearchText(query)), limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeRecent(limit: Int): Flow<List<Food>> =
        database.diaryQueries
            .selectRecentFoods(limit.toLong())
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeHasUnsentChanges(foodId: String): Flow<Boolean> =
        database.outboxQueries
            .countUnsentFor(OutboxEntity.FOOD.dbValue, foodId)
            .asFlow()
            .mapToOne(dispatcher)
            .map { it > 0L }

    override fun observeFavoriteIds(): Flow<Set<String>> =
        queries
            .selectFavoriteIds()
            .asFlow()
            .mapToList(dispatcher)
            .map { it.toSet() }

    override fun observeFavorites(): Flow<List<Food>> =
        queries
            .selectFavoriteFoods()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun toggleFavorite(foodId: String): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val now = clock.nowMillis()
                val existing = queries.selectFavorite(foodId).executeAsOneOrNull()
                val wasFavorite = existing != null && existing.deleted_at == null
                val updatedAt = nextUpdatedAt(now, existing?.updated_at)
                val deletedAt = if (wasFavorite) updatedAt else null
                queries.upsertFavorite(Favorites(foodId, updatedAt, deletedAt))
                outbox.enqueue(
                    OutboxEntity.FAVORITE,
                    foodId,
                    opFor(deletedAt),
                    FavoritePayload.serializer(),
                    FavoritePayload(foodId, updatedAt, deletedAt),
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
        search_key = normalizeSearchText(listOfNotNull(name, brand).joinToString(" ")),
        kcal = per100.kcal,
        protein = per100.protein,
        fat = per100.fat,
        carbs = per100.carbs,
        fiber = per100.fiber,
        sugar = per100.sugar,
        salt = per100.salt,
        source = source.dbValue,
        status = status.dbValue,
        created_by = createdBy,
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = null,
        share_requested = if (shareRequested) 1L else 0L,
        origin = origin.dbValue,
        cached_at = cachedAt,
        catalog_etag = catalogEtag,
        gtin14 = Gtin.gtin14OrNull(gtin),
        median_count = medianCount?.toLong(),
    )

/** A pulled row always has the flag; an outgoing one only when [sendShare]. */
internal fun Foods.toPayload(sendShare: Boolean = true) =
    FoodPayload(
        id,
        gtin,
        name,
        brand,
        Nutrients(kcal, protein, fat, carbs, fiber, sugar, salt),
        source,
        status,
        created_at,
        updated_at,
        (share_requested != 0L).takeIf { sendShare },
    )

internal fun Foods.toDomain() =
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
        createdBy = created_by,
        shareRequested = share_requested != 0L,
        origin = FoodOrigin.fromDb(origin),
        cachedAt = cached_at,
        catalogEtag = catalog_etag,
        medianCount = median_count?.toInt(),
    )

private fun Food_units.toDomain() = FoodUnit(id, food_id, name, grams)

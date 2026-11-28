package app.vyta.shared.food

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.Recipe_items
import app.vyta.shared.db.Recipes
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.opFor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

interface RecipeRepository {
    /**
     * Creates or replaces a recipe and its items (items missing from [recipe] are tombstoned). Unchanged rows
     * are not rewritten; tombstoned ids are never revived; `updated_at` is strictly increasing per row.
     */
    suspend fun save(recipe: Recipe)

    suspend fun get(id: String): Recipe?

    fun observeAll(): Flow<List<Recipe>>

    /** Tombstones the recipe and its items; diary entries keep their nutrient snapshots. */
    suspend fun delete(id: String): Boolean
}

@Serializable
internal data class RecipePayload(
    val id: String,
    val name: String,
    val cookedWeightG: Double,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Serializable
internal data class RecipeItemPayload(
    val id: String,
    val recipeId: String,
    val foodId: String,
    val grams: Double,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

class SqlDelightRecipeRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
) : RecipeRepository {
    private val queries get() = database.recipeQueries

    override suspend fun save(recipe: Recipe) {
        withContext(dispatcher) {
            database.transaction {
                val now = clock.nowMillis()
                val existing = queries.selectRecipeAnyById(recipe.id).executeAsOneOrNull()
                if (existing?.deleted_at == null) {
                    val row = Recipes(recipe.id, recipe.name, recipe.cookedWeightG, recipe.createdAt, now, null)
                    if (existing == null || existing.copy(updated_at = now) != row) {
                        writeRecipe(row.copy(updated_at = nextUpdatedAt(now, existing?.updated_at)))
                    }
                    saveItems(recipe, now)
                }
            }
        }
    }

    private fun saveItems(recipe: Recipe, now: Long) {
        val keep = recipe.items.map { it.id }.toSet()
        val current = queries.selectAllItemsByRecipe(recipe.id).executeAsList().associateBy { it.id }
        current.values
            .filter { it.id !in keep && it.deleted_at == null }
            .forEach {
                val at = nextUpdatedAt(now, it.updated_at)
                writeItem(it.copy(updated_at = at, deleted_at = at))
            }
        recipe.items.forEach { item ->
            val existing = current[item.id]
            val row = Recipe_items(item.id, item.recipeId, item.foodId, item.grams, now, null)
            val sticky = existing?.deleted_at != null
            if (!sticky && (existing == null || existing.copy(updated_at = now) != row)) {
                writeItem(row.copy(updated_at = nextUpdatedAt(now, existing?.updated_at)))
            }
        }
    }

    private fun writeRecipe(row: Recipes) {
        queries.upsertRecipe(row)
        outbox.enqueue(
            OutboxEntity.RECIPE,
            row.id,
            opFor(row.deleted_at),
            RecipePayload.serializer(),
            RecipePayload(row.id, row.name, row.cooked_weight_g, row.created_at, row.updated_at, row.deleted_at),
        )
    }

    private fun writeItem(row: Recipe_items) {
        queries.upsertRecipeItem(row)
        outbox.enqueue(
            OutboxEntity.RECIPE_ITEM,
            row.id,
            opFor(row.deleted_at),
            RecipeItemPayload.serializer(),
            RecipeItemPayload(row.id, row.recipe_id, row.food_id, row.grams, row.updated_at, row.deleted_at),
        )
    }

    override suspend fun get(id: String): Recipe? =
        withContext(dispatcher) {
            queries.selectRecipeById(id).executeAsOneOrNull()?.let { row ->
                row.toDomain(queries.selectItemsByRecipe(id).executeAsList())
            }
        }

    override fun observeAll(): Flow<List<Recipe>> =
        combine(
            queries.selectRecipes().asFlow().mapToList(dispatcher),
            queries.selectItems().asFlow().mapToList(dispatcher),
        ) { recipes, items ->
            val byRecipe = items.groupBy { it.recipe_id }
            recipes.map { it.toDomain(byRecipe[it.id].orEmpty()) }
        }

    override suspend fun delete(id: String): Boolean =
        withContext(dispatcher) {
            database.transactionWithResult {
                val row = queries.selectRecipeById(id).executeAsOneOrNull()
                if (row != null) {
                    val now = clock.nowMillis()
                    queries.selectItemsByRecipe(id).executeAsList().forEach {
                        val at = nextUpdatedAt(now, it.updated_at)
                        writeItem(it.copy(updated_at = at, deleted_at = at))
                    }
                    val at = nextUpdatedAt(now, row.updated_at)
                    writeRecipe(row.copy(updated_at = at, deleted_at = at))
                }
                row != null
            }
        }
}

private fun Recipes.toDomain(items: List<Recipe_items>) =
    Recipe(
        id = id,
        name = name,
        cookedWeightG = cooked_weight_g,
        items = items.map { RecipeItem(it.id, it.recipe_id, it.food_id, it.grams) },
        createdAt = created_at,
        updatedAt = updated_at,
    )

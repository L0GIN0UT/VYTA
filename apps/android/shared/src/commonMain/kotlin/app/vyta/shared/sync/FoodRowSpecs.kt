package app.vyta.shared.sync

import app.vyta.shared.barcode.Gtin
import app.vyta.shared.db.Favorites
import app.vyta.shared.db.Food_units
import app.vyta.shared.db.Foods
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.Recipe_items
import app.vyta.shared.db.Recipes
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.food.FavoritePayload
import app.vyta.shared.food.FoodOrigin
import app.vyta.shared.food.FoodPayload
import app.vyta.shared.food.FoodUnitPayload
import app.vyta.shared.food.RecipeItemPayload
import app.vyta.shared.food.RecipePayload
import app.vyta.shared.food.normalizeSearchText
import kotlinx.serialization.KSerializer

private const val USER_SOURCE = "user"

internal object FoodRowSpec : RowSpec<FoodPayload> {
    override val entity = OutboxEntity.FOOD
    override val serializer: KSerializer<FoodPayload> = FoodPayload.serializer()

    override fun key(row: FoodPayload) = row.id

    override fun updatedAt(row: FoodPayload) = row.updatedAt

    override fun deletedAt(row: FoodPayload): Long? = null

    override fun isValid(row: FoodPayload) = PulledRowValidator.food(row)

    override fun local(database: VytaDatabase, row: FoodPayload) =
        database.foodQueries.selectFoodAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    /** `created_by` is local-only: the pulled user foods belong to the account that is syncing. */
    override fun write(context: ApplyContext, row: FoodPayload) {
        val per100 = row.per100
        context.database.foodQueries.upsertFood(
            Foods(
                id = row.id,
                gtin = row.gtin,
                name = row.name,
                brand = row.brand,
                search_key = normalizeSearchText(listOfNotNull(row.name, row.brand).joinToString(" ")),
                kcal = per100.kcal,
                protein = per100.protein,
                fat = per100.fat,
                carbs = per100.carbs,
                fiber = per100.fiber,
                sugar = per100.sugar,
                salt = per100.salt,
                source = row.source,
                status = row.status,
                created_by = context.ownerId.takeIf { row.source == USER_SOURCE },
                created_at = row.createdAt,
                updated_at = row.updatedAt,
                deleted_at = null,
                share_requested = if (row.shareRequested == true) 1L else 0L,
                origin = FoodOrigin.LOCAL.dbValue,
                cached_at = null,
                catalog_etag = null,
                gtin14 = Gtin.gtin14OrNull(row.gtin),
                median_count = null,
            ),
        )
    }
}

internal object FoodUnitRowSpec : RowSpec<FoodUnitPayload> {
    override val entity = OutboxEntity.FOOD_UNIT
    override val serializer: KSerializer<FoodUnitPayload> = FoodUnitPayload.serializer()

    override fun key(row: FoodUnitPayload) = row.id

    override fun updatedAt(row: FoodUnitPayload) = row.updatedAt

    override fun deletedAt(row: FoodUnitPayload) = row.deletedAt

    override fun isValid(row: FoodUnitPayload) = PulledRowValidator.foodUnit(row)

    override fun local(database: VytaDatabase, row: FoodUnitPayload) =
        database.foodQueries.selectUnitAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: FoodUnitPayload) {
        context.database.foodQueries.upsertUnit(
            Food_units(row.id, row.foodId, row.name, row.grams, row.updatedAt, row.deletedAt),
        )
    }
}

internal object FavoriteRowSpec : RowSpec<FavoritePayload> {
    override val entity = OutboxEntity.FAVORITE
    override val serializer: KSerializer<FavoritePayload> = FavoritePayload.serializer()

    override fun key(row: FavoritePayload) = row.foodId

    override fun updatedAt(row: FavoritePayload) = row.updatedAt

    override fun deletedAt(row: FavoritePayload) = row.deletedAt

    override fun isValid(row: FavoritePayload) = row.foodId.isNotBlank()

    override fun local(database: VytaDatabase, row: FavoritePayload) =
        database.foodQueries.selectFavorite(row.foodId).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: FavoritePayload) {
        context.database.foodQueries.upsertFavorite(Favorites(row.foodId, row.updatedAt, row.deletedAt))
    }
}

internal object RecipeRowSpec : RowSpec<RecipePayload> {
    override val entity = OutboxEntity.RECIPE
    override val serializer: KSerializer<RecipePayload> = RecipePayload.serializer()

    override fun key(row: RecipePayload) = row.id

    override fun updatedAt(row: RecipePayload) = row.updatedAt

    override fun deletedAt(row: RecipePayload) = row.deletedAt

    override fun isValid(row: RecipePayload) = PulledRowValidator.recipe(row)

    override fun local(database: VytaDatabase, row: RecipePayload) =
        database.recipeQueries.selectRecipeAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: RecipePayload) {
        context.database.recipeQueries.upsertRecipe(
            Recipes(row.id, row.name, row.cookedWeightG, row.createdAt, row.updatedAt, row.deletedAt),
        )
    }
}

internal object RecipeItemRowSpec : RowSpec<RecipeItemPayload> {
    override val entity = OutboxEntity.RECIPE_ITEM
    override val serializer: KSerializer<RecipeItemPayload> = RecipeItemPayload.serializer()

    override fun key(row: RecipeItemPayload) = row.id

    override fun updatedAt(row: RecipeItemPayload) = row.updatedAt

    override fun deletedAt(row: RecipeItemPayload) = row.deletedAt

    override fun isValid(row: RecipeItemPayload) = PulledRowValidator.recipeItem(row)

    override fun local(database: VytaDatabase, row: RecipeItemPayload) =
        database.recipeQueries.selectRecipeItemAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: RecipeItemPayload) {
        context.database.recipeQueries.upsertRecipeItem(
            Recipe_items(row.id, row.recipeId, row.foodId, row.grams, row.updatedAt, row.deletedAt),
        )
    }
}

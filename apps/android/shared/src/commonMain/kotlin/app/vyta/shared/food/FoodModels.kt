package app.vyta.shared.food

enum class FoodSource(
    val dbValue: String,
) {
    OFF("off"),
    USER("user"),
    ADMIN("admin"),

    /** "Базовые продукты": curated generic foods of the shared catalog (ADR-0014). Read-only, never owned. */
    REFERENCE("reference"),
    ;

    companion object {
        /** Unknown values (e.g. written by a newer app version) fall back to the least privileged source. */
        fun fromDb(value: String): FoodSource = entries.firstOrNull { it.dbValue == value } ?: USER
    }
}

enum class FoodStatus(
    val dbValue: String,
) {
    /** The author's own food that was not offered to the shared catalog: visible to the author only (ADR-0013). */
    PRIVATE("private"),
    PENDING("pending"),
    APPROVED("approved"),
    REJECTED("rejected"),
    HIDDEN("hidden"),
    ;

    companion object {
        /** Unknown values fall back to HIDDEN so the food is not offered in search. */
        fun fromDb(value: String): FoodStatus = entries.firstOrNull { it.dbValue == value } ?: HIDDEN
    }
}

/** Where a local `foods` row comes from: the user's own food, or a cached copy of a shared catalog food. */
enum class FoodOrigin(
    val dbValue: String,
) {
    LOCAL("local"),
    CATALOG("catalog"),
    ;

    companion object {
        /** Unknown values are treated as cache so that such a row is never adopted, edited or synced. */
        fun fromDb(value: String): FoodOrigin = entries.firstOrNull { it.dbValue == value } ?: CATALOG
    }
}

data class Food(
    val id: String,
    val gtin: String?,
    val name: String,
    val brand: String?,
    val per100: Nutrients,
    val source: FoodSource,
    val status: FoodStatus,
    val createdAt: Long,
    val updatedAt: Long,
    /** Owning user id (local only, never sent to the server); null for OFF/admin foods. */
    val createdBy: String? = null,
    /** The author's request to publish the food in the shared catalog (synced; meaningful for source USER). */
    val shareRequested: Boolean = false,
    val origin: FoodOrigin = FoodOrigin.LOCAL,
    /** Epoch ms of caching; set exactly when [origin] is CATALOG. */
    val cachedAt: Long? = null,
    /** `ETag` of the last by-GTIN answer for a cached food, used to revalidate cheaply. */
    val catalogEtag: String? = null,
    /** Products behind a median reference food (derived from Open Food Facts, ODbL); null otherwise. */
    val medianCount: Int? = null,
) {
    /** A food the user made (not a cached catalog copy): the only kind that is edited in place and synced. */
    val isUserMade: Boolean get() = origin == FoodOrigin.LOCAL && source == FoodSource.USER

    /** [isUserMade] and belonging to [owner] (foods made before the first sign-in have no owner yet). */
    fun isOwnedBy(owner: String?): Boolean = isUserMade && createdBy == owner
}

/** Household measure of a food: "1 piece = 55 g". */
data class FoodUnit(
    val id: String,
    val foodId: String,
    val name: String,
    val grams: Double,
) {
    /** Grams for [quantity] of this unit (e.g. 2.5 spoons). */
    fun toGrams(quantity: Double): Double = grams * quantity
}

data class RecipeItem(
    val id: String,
    val recipeId: String,
    val foodId: String,
    val grams: Double,
)

data class Recipe(
    val id: String,
    val name: String,
    val cookedWeightG: Double,
    val items: List<RecipeItem>,
    val createdAt: Long,
    val updatedAt: Long,
)

/** An ingredient with its food's per-100 g values, input of [RecipeMath.per100]. */
data class Ingredient(
    val per100: Nutrients,
    val grams: Double,
)

object RecipeMath {
    /**
     * Per-100 g values of the cooked dish: the sum of ingredient amounts divided by the cooked weight
     * (so cooking loss/gain is accounted for). [cookedWeightG] must be positive.
     */
    @Suppress("MagicNumber")
    fun per100(ingredients: List<Ingredient>, cookedWeightG: Double): Nutrients {
        require(cookedWeightG > 0.0) { "cookedWeightG must be positive" }
        val total = Nutrients.sum(ingredients.map { it.per100.forGrams(it.grams) })
        return total * (100.0 / cookedWeightG)
    }
}

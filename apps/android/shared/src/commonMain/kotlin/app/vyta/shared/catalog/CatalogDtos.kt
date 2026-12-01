package app.vyta.shared.catalog

import app.vyta.shared.food.Nutrients
import kotlinx.serialization.Serializable

/**
 * Wire models of the catalog API (docs/api/catalog.md); the JSON files in contracts/catalog are the reference
 * answers.
 */

@Serializable
data class CatalogUnitDto(
    val id: String,
    val name: String,
    val grams: Double,
)

@Serializable
data class AttributionDto(
    val source: String,
    val license: String,
    val url: String,
)

@Serializable
data class CatalogFoodDto(
    val id: String,
    val gtin: String? = null,
    val name: String,
    val brand: String? = null,
    val per100: Nutrients,
    val source: String,
    val status: String,
    val owned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val units: List<CatalogUnitDto> = emptyList(),
    val attribution: AttributionDto? = null,
    /** Reference foods computed as the median of Open Food Facts products: how many (ADR-0014 D7). */
    val medianCount: Int? = null,
)

/** Per-100 values of a draft: any of them may be unknown. */
@Serializable
data class PrefillPer100Dto(
    val kcal: Double? = null,
    val protein: Double? = null,
    val fat: Double? = null,
    val carbs: Double? = null,
    val fiber: Double? = null,
    val sugar: Double? = null,
    val salt: Double? = null,
)

@Serializable
data class PrefillDto(
    val name: String? = null,
    val brand: String? = null,
    val per100: PrefillPer100Dto = PrefillPer100Dto(),
)

/** Open Food Facts knows the code but its data failed our checks: a draft to confirm, never a food. */
@Serializable
data class NeedsReviewDto(
    val gtin: String,
    val prefill: PrefillDto,
    val flags: List<String> = emptyList(),
    val attribution: AttributionDto? = null,
)

@Serializable
data class FoodsByIdsDto(
    val foods: List<CatalogFoodDto> = emptyList(),
    val missing: List<String> = emptyList(),
)

@Serializable
data class FoodSearchDto(
    val foods: List<CatalogFoodDto> = emptyList(),
    val nextCursor: String? = null,
)

/** Discriminated by `result`; decoded by hand in the API because the two shapes share no fields. */
internal const val RESULT_FOUND = "found"
internal const val RESULT_NEEDS_REVIEW = "needs_review"

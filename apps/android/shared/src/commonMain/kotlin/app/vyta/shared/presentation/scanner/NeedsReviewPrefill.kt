package app.vyta.shared.presentation.scanner

import app.vyta.shared.catalog.NeedsReviewDto
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.asField

/**
 * The manual food form's start values for a draft: what the catalog knows is filled in, the rest stays empty so the
 * user types it from the pack. [code] is the number as printed on the pack, which is what the form shows.
 */
internal fun NeedsReviewDto.toManualFoodPrefill(code: String): ManualFoodPrefill =
    ManualFoodPrefill(
        name = prefill.name.orEmpty(),
        brand = prefill.brand.orEmpty(),
        gtin = code,
        kcal = prefill.per100.kcal.asField(),
        protein = prefill.per100.protein.asField(),
        fat = prefill.per100.fat.asField(),
        carbs = prefill.per100.carbs.asField(),
        fiber = prefill.per100.fiber.asField(),
        sugar = prefill.per100.sugar.asField(),
        salt = prefill.per100.salt.asField(),
    )

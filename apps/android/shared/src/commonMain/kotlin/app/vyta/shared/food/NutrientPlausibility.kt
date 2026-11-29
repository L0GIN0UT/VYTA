package app.vyta.shared.food

import kotlin.math.abs

/** Size limits shared by use cases and the schema CHECKs. */
object Limits {
    const val MAX_ENTRY_GRAMS = 5000.0
    const val MAX_UNIT_GRAMS = 2000.0
    const val MAX_WATER_ML = 5000

    /** 10 ingredients of at most [MAX_ENTRY_GRAMS] each. */
    const val MAX_COOKED_WEIGHT_G = 50_000.0

    /** Food, brand, unit and recipe names; mirrored by the server (see docs/architecture.md section 6). */
    const val MAX_NAME_LENGTH = 200
    const val MAX_MEAL_SLOT_NAME_LENGTH = 100
    const val MAX_GTIN_LENGTH = 32
    const val MAX_MEAL_SLOT_KEY_LENGTH = 64

    /** Server cap of `meal_slot.sort_order`. */
    const val MAX_SORT_ORDER = 1_000_000
}

/** Sanity rules for per-100 g values entered by a user (or read from a label). */
object NutrientPlausibility {
    /** Most kcal 100 g of anything can hold: pure fat is 9 kcal/g, 100 g * 9.02. */
    const val MAX_KCAL_PER_100G = 902.0

    private const val MAX_GRAMS_PER_100G = 100.0
    private const val SUM_EPSILON = 0.5
    private const val KCAL_PER_G_PROTEIN_CARBS = 4.0
    private const val KCAL_PER_G_FAT = 9.0
    private const val KCAL_PER_G_FIBER = 2.0
    private const val KCAL_TOLERANCE_ABS = 20.0
    private const val KCAL_TOLERANCE_REL = 0.2

    /**
     * Name of the first violated hard rule (usable as `DomainError.Invalid.field`), or null if plausible:
     * every value finite and >= 0; kcal <= 902; each of protein/fat/carbs/fiber/sugar/salt <= 100 g;
     * protein + fat + carbs (+ fiber when known) <= 100.5 g ("macros"); sugar <= carbs + 0.5.
     *
     * Note for a future Open Food Facts import: US-style labels report total carbohydrate *including* fiber.
     * Normalize to carbs excluding fiber before saving, otherwise "macros" and the kcal check double count fiber.
     */
    fun violation(n: Nutrients): String? =
        fields(n).firstOrNull { (_, value) -> value != null && !(value.isFinite() && value >= 0.0) }?.first
            ?: fields(n).firstOrNull { (name, value) -> value != null && value > limit(name) }?.first
            ?: "macros".takeIf { macrosExceedWeight(n) }
            ?: "sugar".takeIf { (n.sugar ?: 0.0) > n.carbs + SUM_EPSILON }

    /** True if protein + fat + carbs (+ fiber when known) exceed 100 g (+0.5 epsilon) per 100 g. */
    fun macrosExceedWeight(n: Nutrients): Boolean =
        n.protein + n.fat + n.carbs + (n.fiber ?: 0.0) > MAX_GRAMS_PER_100G + SUM_EPSILON

    /**
     * Soft check: label kcal differs from 4P + 4C + 9F (+ 2 per g of fiber when known) by more than
     * max(20 kcal, 20% of the larger of the two), so the verdict is the same whichever side was mistyped.
     * (The server cleaning of Open Food Facts data uses its own 15% rule on purpose: it judges imported labels.)
     */
    fun kcalMismatch(n: Nutrients): Boolean {
        val expected = expectedKcal(n)
        return abs(n.kcal - expected) > maxOf(KCAL_TOLERANCE_ABS, KCAL_TOLERANCE_REL * maxOf(n.kcal, expected))
    }

    /** What the label kcal should be by the macros: 4 per g of protein and carbs, 9 per g of fat, 2 per g of fibre. */
    fun expectedKcal(n: Nutrients): Double =
        KCAL_PER_G_PROTEIN_CARBS * (n.protein + n.carbs) + KCAL_PER_G_FAT * n.fat +
            KCAL_PER_G_FIBER * (n.fiber ?: 0.0)

    private fun limit(field: String) = if (field == "kcal") MAX_KCAL_PER_100G else MAX_GRAMS_PER_100G

    private fun fields(n: Nutrients): List<Pair<String, Double?>> =
        listOf(
            "kcal" to n.kcal,
            "protein" to n.protein,
            "fat" to n.fat,
            "carbs" to n.carbs,
            "fiber" to n.fiber,
            "sugar" to n.sugar,
            "salt" to n.salt,
        )
}

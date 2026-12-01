package app.vyta.shared.sync

import app.vyta.shared.common.codePointLength
import app.vyta.shared.common.hasForbiddenChars
import app.vyta.shared.common.isValidName
import app.vyta.shared.diary.DiaryDayPayload
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.MealSlotPayload
import app.vyta.shared.diary.WaterEntryPayload
import app.vyta.shared.food.FoodPayload
import app.vyta.shared.food.FoodUnitPayload
import app.vyta.shared.food.Limits
import app.vyta.shared.food.NutrientPlausibility
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.RecipeItemPayload
import app.vyta.shared.food.RecipePayload
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.GoalsLimits
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.goals.isInRange
import app.vyta.shared.goals.isWithinBounds
import app.vyta.shared.weight.WeightEntryPayload
import kotlinx.datetime.LocalDate

private const val MAX_MINUTE_OF_DAY = 1439
private val FOOD_SOURCES = setOf("off", "user", "admin", "reference")
private val FOOD_STATUSES = setOf("private", "pending", "approved", "rejected", "hidden")
private val ENTRY_STATUSES = setOf("draft", "recognizing", "confirmed")
private val DATE_SHAPE = Regex("""\d{4}-\d{2}-\d{2}""")

/**
 * Mirrors the local CHECK constraints (and the server limits) for rows coming from the server. A row that
 * fails here would crash the whole page transaction in SQLite, so it is skipped and logged instead.
 */
@Suppress("TooManyFunctions")
internal object PulledRowValidator {
    fun food(row: FoodPayload): Boolean =
        validName(row.name) &&
            (row.brand == null || isValidName(row.brand, Limits.MAX_NAME_LENGTH)) &&
            (row.gtin == null || validGtin(row.gtin)) &&
            NutrientPlausibility.violation(row.per100) == null &&
            row.source in FOOD_SOURCES &&
            row.status in FOOD_STATUSES &&
            row.updatedAt >= row.createdAt

    fun foodUnit(row: FoodUnitPayload): Boolean =
        validName(row.name) && positiveAtMost(row.grams, Limits.MAX_UNIT_GRAMS)

    fun recipe(row: RecipePayload): Boolean =
        validName(row.name) && row.cookedWeightG.isFinite() && row.cookedWeightG > 0.0 &&
            row.cookedWeightG <= Limits.MAX_COOKED_WEIGHT_G &&
            row.updatedAt >= row.createdAt

    fun recipeItem(row: RecipeItemPayload): Boolean =
        row.recipeId.isNotBlank() && row.foodId.isNotBlank() && positiveAtMost(row.grams, Limits.MAX_ENTRY_GRAMS)

    fun diaryEntry(row: DiaryEntryPayload): Boolean =
        validDate(row.date) &&
            validKey(row.mealSlot) &&
            positiveAtMost(row.grams, Limits.MAX_ENTRY_GRAMS) &&
            row.status in ENTRY_STATUSES &&
            (row.foodId == null || row.recipeId == null) &&
            (
                row.status != "confirmed" ||
                    ((row.foodId != null || row.recipeId != null) && row.nutrientsSnapshot != null)
            ) &&
            (row.nutrientsSnapshot == null || validSnapshot(row.nutrientsSnapshot)) &&
            row.updatedAt >= row.createdAt

    fun diaryDay(row: DiaryDayPayload): Boolean = validDate(row.date)

    fun waterEntry(row: WaterEntryPayload): Boolean =
        validDate(row.date) && row.ml in 1..Limits.MAX_WATER_ML && row.updatedAt >= row.createdAt

    fun profile(row: ProfilePayload): Boolean = row.isWithinBounds()

    fun goalPlan(row: GoalPlanPayload): Boolean = row.isWithinBounds()

    fun weightEntry(row: WeightEntryPayload): Boolean =
        validDate(row.date) &&
            LocalDate.parse(row.date) >= GoalsLimits.MIN_DATE &&
            row.weightKg.isInRange(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG) &&
            row.updatedAt >= row.createdAt &&
            (row.deletedAt == null || row.deletedAt == row.updatedAt)

    fun mealSlot(row: MealSlotPayload): Boolean =
        validKey(row.key) && isValidName(row.name, Limits.MAX_MEAL_SLOT_NAME_LENGTH) &&
            row.sortOrder in 0..Limits.MAX_SORT_ORDER && row.defaultMinute in 0..MAX_MINUTE_OF_DAY
}

private fun validGtin(gtin: String) = gtin.codePointLength() <= Limits.MAX_GTIN_LENGTH && !gtin.hasForbiddenChars()

private fun validName(name: String) = isValidName(name, Limits.MAX_NAME_LENGTH)

private fun validKey(key: String) =
    key.isNotBlank() && key.codePointLength() <= Limits.MAX_MEAL_SLOT_KEY_LENGTH && !key.hasForbiddenChars()

private fun positiveAtMost(value: Double, max: Double) = value.isFinite() && value > 0.0 && value <= max

private fun validDate(date: String): Boolean =
    DATE_SHAPE.matches(date) && runCatching { LocalDate.parse(date) }.isSuccess

private fun validSnapshot(n: Nutrients): Boolean =
    listOfNotNull(n.kcal, n.protein, n.fat, n.carbs, n.fiber, n.sugar, n.salt).all { it.isFinite() && it >= 0.0 }

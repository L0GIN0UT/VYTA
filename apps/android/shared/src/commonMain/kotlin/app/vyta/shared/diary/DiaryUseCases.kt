package app.vyta.shared.diary

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.flatMap
import app.vyta.shared.common.invalid
import app.vyta.shared.common.map
import app.vyta.shared.common.notFound
import app.vyta.shared.food.ComputeRecipePer100
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.Limits
import app.vyta.shared.food.NutrientPlausibility
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.Recipe
import app.vyta.shared.food.RecipeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

sealed interface EntryTarget {
    data class OfFood(
        val foodId: String,
    ) : EntryTarget

    data class OfRecipe(
        val recipeId: String,
    ) : EntryTarget
}

/** How much was eaten: plain grams (ml for liquids, 1:1), or a household unit times a quantity. */
sealed interface Portion {
    data class Grams(
        val grams: Double,
    ) : Portion

    data class OfUnit(
        val unitId: String,
        val quantity: Double,
    ) : Portion
}

data class AddEntryRequest(
    val date: LocalDate,
    val mealSlot: String,
    val target: EntryTarget,
    val portion: Portion,
)

private data class ResolvedPortion(
    val grams: Double,
    val unitId: String?,
)

private fun Double.isPositive() = isFinite() && this > 0.0

private fun checkedGrams(grams: Double, unitId: String?): DomainResult<ResolvedPortion> =
    if (grams.isPositive() && grams <= Limits.MAX_ENTRY_GRAMS) {
        DomainResult.Success(ResolvedPortion(grams, unitId))
    } else {
        invalid("grams")
    }

/**
 * Grams and unit id for [portion]. [foodId] is null for recipes, which have no household units
 * (a unit portion then is invalid("portion")).
 */
private suspend fun FoodRepository.resolve(portion: Portion, foodId: String?): DomainResult<ResolvedPortion> =
    when (portion) {
        is Portion.Grams -> checkedGrams(portion.grams, null)
        is Portion.OfUnit -> resolveUnit(portion, foodId)
    }

private suspend fun FoodRepository.resolveUnit(
    portion: Portion.OfUnit,
    foodId: String?,
): DomainResult<ResolvedPortion> {
    val unit = unit(portion.unitId)
    return when {
        foodId == null -> invalid("portion")
        !portion.quantity.isPositive() -> invalid("quantity")
        unit == null || unit.foodId != foodId -> notFound("food_unit", portion.unitId)
        else -> checkedGrams(unit.toGrams(portion.quantity), unit.id)
    }
}

private suspend fun MealSlotRepository.require(key: String?): DomainResult<Unit> =
    if (key == null || get(key) != null) DomainResult.Success(Unit) else invalid("mealSlot")

/** Logs a food or recipe portion; the nutrient snapshot is taken now and never follows later catalog edits. */
@Suppress("LongParameterList") // constructor-injected collaborators of one use case
class AddDiaryEntry(
    private val diary: DiaryRepository,
    private val foods: FoodRepository,
    private val recipes: RecipeRepository,
    private val slots: MealSlotRepository,
    private val computeRecipePer100: ComputeRecipePer100,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(request: AddEntryRequest): DomainResult<DiaryEntry> =
        slots
            .require(request.mealSlot)
            .flatMap { per100(request.target) }
            .flatMap { per100 ->
                foods.resolve(request.portion, (request.target as? EntryTarget.OfFood)?.foodId).map { portion ->
                    build(request, per100, portion)
                }
            }.map { entry ->
                diary.insert(listOf(entry))
                entry
            }

    /**
     * Whether [date] was marked complete. Logging into a closed day keeps it closed, so callers use this to say
     * "итог дня обновлён" instead of the usual confirmation.
     */
    suspend fun isDayClosed(date: LocalDate): Boolean = diary.observeDay(date).first().completed

    private suspend fun per100(target: EntryTarget): DomainResult<Nutrients> =
        when (target) {
            is EntryTarget.OfFood -> {
                foods.get(target.foodId)?.let { DomainResult.Success(it.per100) } ?: notFound("food", target.foodId)
            }

            is EntryTarget.OfRecipe -> {
                recipes.get(target.recipeId)?.let { recipePer100(it) } ?: notFound("recipe", target.recipeId)
            }
        }

    /** Refuses recipes saved before plausibility became a hard rule: their per-100 g values are impossible. */
    private suspend fun recipePer100(recipe: Recipe): DomainResult<Nutrients> =
        computeRecipePer100(recipe).flatMap { per100 ->
            if (NutrientPlausibility.violation(per100) != null) invalid("recipe") else DomainResult.Success(per100)
        }

    private fun build(
        request: AddEntryRequest,
        per100: Nutrients,
        portion: ResolvedPortion,
    ): DiaryEntry {
        val now = clock.nowMillis()
        return DiaryEntry(
            id = ids.newId(),
            date = request.date,
            mealSlot = request.mealSlot,
            foodId = (request.target as? EntryTarget.OfFood)?.foodId,
            recipeId = (request.target as? EntryTarget.OfRecipe)?.recipeId,
            grams = portion.grams,
            unitId = portion.unitId,
            snapshot = per100.forGrams(portion.grams),
            status = EntryStatus.CONFIRMED,
            createdAt = now,
            updatedAt = now,
        )
    }
}

/**
 * Changes portion and/or meal slot. A new portion rescales the entry's own snapshot (not the current
 * catalog values), so history stays stable. A change that results in identical content writes nothing.
 */
class UpdateDiaryEntry(
    private val diary: DiaryRepository,
    private val foods: FoodRepository,
    private val slots: MealSlotRepository,
    private val clock: AppClock,
) {
    suspend operator fun invoke(
        id: String,
        portion: Portion? = null,
        mealSlot: String? = null,
    ): DomainResult<DiaryEntry> {
        val entry = diary.get(id) ?: return notFound("diary_entry", id)
        return slots
            .require(mealSlot)
            .flatMap { changedPortion(entry, portion) }
            .map { it.copy(mealSlot = mealSlot ?: it.mealSlot) }
            .flatMap { changed -> persist(entry, changed) }
    }

    private suspend fun changedPortion(entry: DiaryEntry, portion: Portion?): DomainResult<DiaryEntry> =
        if (portion == null) {
            DomainResult.Success(entry)
        } else {
            foods.resolve(portion, entry.foodId).map {
                entry.copy(
                    grams = it.grams,
                    unitId = it.unitId,
                    snapshot = entry.snapshot?.times(it.grams / entry.grams),
                )
            }
        }

    private suspend fun persist(original: DiaryEntry, changed: DiaryEntry): DomainResult<DiaryEntry> =
        if (changed == original) {
            DomainResult.Success(original)
        } else {
            diary.update(changed.copy(updatedAt = clock.nowMillis()))?.let { DomainResult.Success(it) }
                ?: notFound("diary_entry", original.id)
        }
}

class DeleteDiaryEntry(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(id: String): DomainResult<Unit> =
        if (diary.delete(id)) DomainResult.Success(Unit) else notFound("diary_entry", id)
}

/**
 * Copies confirmed entries (drafts and recognizing entries are skipped) as new rows with new ids.
 * Snapshots are copied as-is. Copies get `createdAt = updatedAt = now + index` to keep the original order.
 */
class CopyDiaryEntries(
    private val diary: DiaryRepository,
    private val slots: MealSlotRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    /** Copies one meal slot of [sourceDate] to [targetSlot] of [targetDate]. */
    suspend fun copyMeal(
        sourceDate: LocalDate,
        sourceSlot: String,
        targetDate: LocalDate,
        targetSlot: String,
    ): DomainResult<List<DiaryEntry>> =
        slots
            .require(targetSlot)
            .flatMap { copy(diary.entries(sourceDate, sourceSlot), targetDate) { targetSlot } }

    /** Copies the whole day, keeping each entry's meal slot. */
    suspend fun copyDay(sourceDate: LocalDate, targetDate: LocalDate): DomainResult<List<DiaryEntry>> =
        copy(diary.entries(sourceDate), targetDate) { it.mealSlot }

    /** Copies the same meal slot from the day before [date] into [date]. */
    suspend fun repeatYesterdayMeal(date: LocalDate, mealSlot: String): DomainResult<List<DiaryEntry>> =
        copyMeal(date.minus(1, DateTimeUnit.DAY), mealSlot, date, mealSlot)

    private suspend fun copy(
        source: List<DiaryEntry>,
        targetDate: LocalDate,
        slotOf: (DiaryEntry) -> String,
    ): DomainResult<List<DiaryEntry>> {
        val now = clock.nowMillis()
        val copies =
            source
                .filter { it.status == EntryStatus.CONFIRMED }
                .mapIndexed { index, entry ->
                    entry.copy(
                        id = ids.newId(),
                        date = targetDate,
                        mealSlot = slotOf(entry),
                        createdAt = now + index,
                        updatedAt = now + index,
                    )
                }
        if (copies.isNotEmpty()) diary.insert(copies)
        return DomainResult.Success(copies)
    }
}

class AddWater(
    private val diary: DiaryRepository,
) {
    /** Returns the new water entry. */
    suspend operator fun invoke(date: LocalDate, ml: Int): DomainResult<WaterEntry> =
        if (ml in 1..Limits.MAX_WATER_ML) DomainResult.Success(diary.addWater(date, ml)) else invalid("ml")
}

/** Undoes the most recent water entry of the day (tombstone). */
class UndoWater(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(date: LocalDate): DomainResult<WaterEntry> =
        diary.undoLastWater(date)?.let { DomainResult.Success(it) } ?: notFound("water_entry", date.toString())
}

/** Marks the day complete or open again. A local write that has no failure the user could act on, so no result. */
class SetDayCompleted(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(date: LocalDate, completed: Boolean) = diary.setCompleted(date, completed)
}

class ObserveDay(
    private val diary: DiaryRepository,
) {
    operator fun invoke(date: LocalDate): Flow<DiaryDay> = diary.observeDay(date)
}

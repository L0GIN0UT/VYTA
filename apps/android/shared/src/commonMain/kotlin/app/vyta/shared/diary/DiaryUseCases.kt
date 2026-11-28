package app.vyta.shared.diary

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.food.ComputeRecipePer100
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.RecipeRepository
import kotlinx.coroutines.flow.Flow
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

/** How much was eaten: plain grams (or ml), or a household unit times a quantity. */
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

private fun Double.isPositive() = isFinite() && this > 0.0

/** Grams and unit id for a portion of food [foodId]; null foodId (recipes) allows only plain grams. */
private suspend fun FoodRepository.resolve(portion: Portion, foodId: String?): DomainResult<Pair<Double, String?>> =
    when (portion) {
        is Portion.Grams -> {
            if (portion.grams.isPositive()) DomainResult.Success(portion.grams to null) else invalid("grams")
        }

        is Portion.OfUnit -> {
            val unit = unit(portion.unitId)
            when {
                !portion.quantity.isPositive() -> invalid("quantity")
                unit == null || unit.foodId != foodId -> notFound("food_unit", portion.unitId)
                else -> DomainResult.Success(unit.toGrams(portion.quantity) to unit.id)
            }
        }
    }

/** Logs a food or recipe portion; the nutrient snapshot is taken now and never follows later catalog edits. */
class AddDiaryEntry(
    private val diary: DiaryRepository,
    private val foods: FoodRepository,
    private val recipes: RecipeRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(request: AddEntryRequest): DomainResult<DiaryEntry> {
        val target = request.target
        val foodId = (target as? EntryTarget.OfFood)?.foodId
        val per100 =
            when (target) {
                is EntryTarget.OfFood -> {
                    foods.get(target.foodId)?.per100 ?: return notFound("food", target.foodId)
                }

                is EntryTarget.OfRecipe -> {
                    val recipe = recipes.get(target.recipeId) ?: return notFound("recipe", target.recipeId)
                    when (val computed = ComputeRecipePer100(foods)(recipe)) {
                        is DomainResult.Success -> computed.value
                        is DomainResult.Failure -> return computed
                    }
                }
            }
        val (grams, unitId) =
            when (val resolved = foods.resolve(request.portion, foodId)) {
                is DomainResult.Success -> resolved.value
                is DomainResult.Failure -> return resolved
            }
        val now = clock.nowMillis()
        val entry =
            DiaryEntry(
                id = ids.newId(),
                date = request.date,
                mealSlot = request.mealSlot,
                foodId = foodId,
                recipeId = (target as? EntryTarget.OfRecipe)?.recipeId,
                grams = grams,
                unitId = unitId,
                snapshot = per100.forGrams(grams),
                status = EntryStatus.CONFIRMED,
                createdAt = now,
                updatedAt = now,
            )
        diary.insert(listOf(entry))
        return DomainResult.Success(entry)
    }
}

/**
 * Changes portion and/or meal slot. A new portion rescales the entry's own snapshot (not the current
 * catalog values), so history stays stable.
 */
class UpdateDiaryEntry(
    private val diary: DiaryRepository,
    private val foods: FoodRepository,
    private val clock: AppClock,
) {
    suspend operator fun invoke(
        id: String,
        portion: Portion? = null,
        mealSlot: String? = null,
    ): DomainResult<DiaryEntry> {
        val entry = diary.get(id) ?: return notFound("diary_entry", id)
        var updated = entry
        if (portion != null) {
            val (grams, unitId) =
                when (val resolved = foods.resolve(portion, entry.foodId)) {
                    is DomainResult.Success -> resolved.value
                    is DomainResult.Failure -> return resolved
                }
            updated =
                updated.copy(grams = grams, unitId = unitId, snapshot = entry.snapshot?.times(grams / entry.grams))
        }
        if (mealSlot != null) updated = updated.copy(mealSlot = mealSlot)
        updated = updated.copy(updatedAt = clock.nowMillis())
        return if (diary.update(updated)) DomainResult.Success(updated) else notFound("diary_entry", id)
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
 * Snapshots are copied as-is. Copies get `createdAt = now + index` to keep the original order.
 */
class CopyDiaryEntries(
    private val diary: DiaryRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    /** Copies one meal slot of [sourceDate] to [targetSlot] of [targetDate]. */
    suspend fun copyMeal(
        sourceDate: LocalDate,
        sourceSlot: String,
        targetDate: LocalDate,
        targetSlot: String,
    ): DomainResult<List<DiaryEntry>> = copy(diary.entries(sourceDate, sourceSlot), targetDate) { targetSlot }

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
                        updatedAt = now,
                    )
                }
        if (copies.isNotEmpty()) diary.insert(copies)
        return DomainResult.Success(copies)
    }
}

private const val MAX_WATER_STEP_ML = 5000

class AddWater(
    private val diary: DiaryRepository,
) {
    /** Returns the day's new water total in ml. */
    suspend operator fun invoke(date: LocalDate, ml: Int): DomainResult<Int> =
        if (ml in 1..MAX_WATER_STEP_ML) DomainResult.Success(diary.adjustWater(date, ml)) else invalid("ml")
}

/** Reverts a previous [AddWater] of the same amount; never goes below 0. */
class UndoWater(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(date: LocalDate, ml: Int): DomainResult<Int> =
        if (ml in 1..MAX_WATER_STEP_ML) DomainResult.Success(diary.adjustWater(date, -ml)) else invalid("ml")
}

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

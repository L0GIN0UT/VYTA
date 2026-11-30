package app.vyta.shared.diary

import app.vyta.shared.food.FoodRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/**
 * What the user last ate of a food, as one tap can repeat it: "125 г · 83 ккал, вчера". [quantity] is shown to the
 * user, [portion] is what logging it again sends to [AddDiaryEntry].
 */
data class LastPortion(
    val quantity: ItemQuantity,
    val portion: Portion,
    val kcal: Int,
    val date: LocalDate,
)

/** The last confirmed portion of each recently eaten food, by food id. */
class ObserveLastPortions(
    private val diary: DiaryRepository,
    private val foods: FoodRepository,
) {
    operator fun invoke(limit: Int = DEFAULT_LIMIT): Flow<Map<String, LastPortion>> =
        diary.observeLastPortions(limit).map { entries ->
            buildMap {
                for (entry in entries) {
                    val foodId = entry.foodId ?: continue
                    lastPortionOf(entry)?.let { put(foodId, it) }
                }
            }
        }

    /** Null without a nutrient snapshot: a "+" row would promise "0 ккал" for a portion whose energy is unknown. */
    private suspend fun lastPortionOf(entry: DiaryEntry): LastPortion? {
        val kcal = entry.snapshot?.kcal?.roundToInt() ?: return null
        val unit = entry.unitId?.let { foods.unit(it) }
        return if (unit == null) {
            LastPortion(ItemQuantity.Mass(entry.grams), Portion.Grams(entry.grams), kcal, entry.date)
        } else {
            val count = entry.grams / unit.grams
            LastPortion(
                ItemQuantity.Household(unit.id, unit.name, count, unit.grams),
                Portion.OfUnit(unit.id, count),
                kcal,
                entry.date,
            )
        }
    }

    private companion object {
        const val DEFAULT_LIMIT = 30
    }
}

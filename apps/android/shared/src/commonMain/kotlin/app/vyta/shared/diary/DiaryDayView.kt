package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PartialSum
import app.vyta.shared.format.DayProgress
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/** How much of an item was eaten, as the user entered it: plain mass (g, ml 1:1) or a household unit. */
sealed interface ItemQuantity {
    val grams: Double

    data class Mass(
        override val grams: Double,
    ) : ItemQuantity

    /** [quantity] of [unitName] ("1 шт", "2 ч. л."), [unitGrams] grams each. */
    data class Household(
        val unitId: String,
        val unitName: String,
        val quantity: Double,
        val unitGrams: Double,
    ) : ItemQuantity {
        override val grams: Double get() = quantity * unitGrams
    }
}

/**
 * One logged entry as the diary shows it. [name] is null when the food is not known (a photo draft that is not
 * matched yet, or a food that is gone); the UI then uses a generic label. [nutrients] are the absolute amounts of
 * the portion (the entry's own snapshot), null for a draft without any.
 */
data class DiaryItem(
    val entryId: String,
    val name: String?,
    val quantity: ItemQuantity,
    val nutrients: Nutrients?,
) {
    val kcal: Int get() = (nutrients?.kcal ?: 0.0).roundToInt()

    /** The same item with another portion; the nutrients scale with the grams, as [UpdateDiaryEntry] stores them. */
    fun withQuantity(newQuantity: ItemQuantity): DiaryItem =
        copy(
            quantity = newQuantity,
            nutrients = nutrients?.times(newQuantity.grams / quantity.grams),
        )
}

/** Energy and macros summed over items; unknown items count as zero. Rounded only for display. */
data class MacroSums(
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
) {
    val kcalRounded: Int get() = kcal.roundToInt()
    val proteinRounded: Int get() = protein.roundToInt()
    val fatRounded: Int get() = fat.roundToInt()
    val carbsRounded: Int get() = carbs.roundToInt()

    companion object {
        fun of(items: List<DiaryItem>): MacroSums {
            val all = items.mapNotNull { it.nutrients }
            return MacroSums(
                kcal = all.sumOf { it.kcal },
                protein = all.sumOf { it.protein },
                fat = all.sumOf { it.fat },
                carbs = all.sumOf { it.carbs },
            )
        }
    }
}

/**
 * Fibre, sugar and salt over some items. Each is a [PartialSum]: when a food has no value the total is only a lower
 * bound and must be shown as "at least".
 */
data class DetailSums(
    val fiber: PartialSum,
    val sugar: PartialSum,
    val salt: PartialSum,
) {
    companion object {
        val EMPTY = DetailSums(PartialSum.of(emptyList()), PartialSum.of(emptyList()), PartialSum.of(emptyList()))

        fun of(items: List<DiaryItem>): DetailSums {
            val all = items.mapNotNull { it.nutrients }
            return DetailSums(
                PartialSum.of(all.map { it.fiber }),
                PartialSum.of(all.map { it.sugar }),
                PartialSum.of(all.map { it.salt }),
            )
        }
    }
}

enum class DraftPhase {
    /** The photo is still being recognized. */
    RECOGNIZING,

    /** Recognition finished; waits for the user's review. */
    READY,
}

/** Unconfirmed entries of one slot (photo drafts): never part of the totals. */
data class DraftView(
    val phase: DraftPhase,
    val kcal: Int,
    val items: List<DiaryItem>,
)

/**
 * One meal slot of one day. [slotName] is the stored (user-renamable) name, null for a slot key that is not known
 * locally (the UI shows a generic label). [usualMinute] is the slot's usual time (minutes since midnight).
 * [firstMinute] is when the first confirmed entry was logged, only for entries logged on the day itself: an entry
 * added today to a past day says nothing about when that meal was eaten.
 * [yesterday] are the confirmed items of the same slot on the previous day, offered for "repeat" in an empty slot
 * of today.
 */
data class MealView(
    val slotKey: String,
    val slotName: String?,
    val usualMinute: Int?,
    val firstMinute: Int?,
    val items: List<DiaryItem>,
    val draft: DraftView?,
    val yesterday: List<DiaryItem>,
) {
    val sums: MacroSums = MacroSums.of(items)
    val details: DetailSums = DetailSums.of(items)
    val kcal: Int get() = sums.kcalRounded
    val isEmpty: Boolean get() = items.isEmpty() && draft == null
}

/** The targets of the plan in force on a day. */
data class DayPlan(
    val kcal: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
)

/** Everything the diary screen shows for one day, derived in one place so the UI only lays it out. */
data class DiaryDayView(
    val date: LocalDate,
    val isToday: Boolean,
    val meals: List<MealView>,
    val eaten: MacroSums,
    val plan: DayPlan?,
    val progress: DayProgress,
    val waterMl: Int,
    val waterGoalMl: Int,
    /** Only set when the day is over the plan: the context that makes one such day calm. */
    val weekAverage: WeekAverage?,
    /** Protein still missing to the plan today (grams); null when not meaningful. */
    val proteinLeftG: Int?,
    /** Fibre, sugar and salt of the day; shown only when the user asked for details everywhere. */
    val details: DetailSums = DetailSums.EMPTY,
    /** The day is before today (the hero then reads "Съедено X из N"). */
    val isPast: Boolean = false,
    /** The user marked the day as complete ("День закрыт"); adding to it keeps it closed. */
    val completed: Boolean = false,
) {
    val hasConfirmedEntries: Boolean get() = meals.any { it.items.isNotEmpty() }
    val recognizing: List<MealView> get() = meals.filter { it.draft?.phase == DraftPhase.RECOGNIZING }

    companion object {
        /**
         * Provisional daily water target: there is no setting for it yet. About two litres is the usual rule of
         * thumb for adults and is shown only as a neutral reference, never as a requirement.
         */
        const val DEFAULT_WATER_GOAL_ML = 2000

        /** A protein hint is worth showing from this many missing grams (about one portion of curd). */
        const val MIN_PROTEIN_LEFT_G = 20
    }
}

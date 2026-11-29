package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.PartialSum
import kotlinx.datetime.LocalDate

enum class EntryStatus(
    val dbValue: String,
) {
    DRAFT("draft"),
    RECOGNIZING("recognizing"),
    CONFIRMED("confirmed"),
    ;

    companion object {
        /** Unknown values fall back to DRAFT, so the entry is shown but excluded from totals. */
        fun fromDb(value: String): EntryStatus = entries.firstOrNull { it.dbValue == value } ?: DRAFT
    }
}

/**
 * One logged portion. Exactly one of [foodId]/[recipeId] is set for confirmed entries; photo drafts
 * may have neither (and no [snapshot]) until recognition is confirmed.
 * [snapshot] holds the absolute nutrients of the portion at write time and is not affected by later
 * edits of the catalog food.
 */
data class DiaryEntry(
    val id: String,
    val date: LocalDate,
    val mealSlot: String,
    val foodId: String?,
    val recipeId: String?,
    val grams: Double,
    val unitId: String?,
    val snapshot: Nutrients?,
    val status: EntryStatus,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Day sums over confirmed entries only: drafts and recognizing entries are excluded.
 * kcal/protein/fat/carbs are always known. fiber/sugar/salt are [PartialSum]s: when `unknown > 0`
 * the value is only a lower bound and must be shown as such ("at least X, no data for N of M").
 */
data class DayTotals(
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val fiber: PartialSum,
    val sugar: PartialSum,
    val salt: PartialSum,
    val confirmedCount: Int,
) {
    companion object {
        fun of(entries: List<DiaryEntry>): DayTotals {
            val snapshots = entries.filter { it.status == EntryStatus.CONFIRMED }.mapNotNull { it.snapshot }
            return DayTotals(
                kcal = snapshots.sumOf { it.kcal },
                protein = snapshots.sumOf { it.protein },
                fat = snapshots.sumOf { it.fat },
                carbs = snapshots.sumOf { it.carbs },
                fiber = PartialSum.of(snapshots.map { it.fiber }),
                sugar = PartialSum.of(snapshots.map { it.sugar }),
                salt = PartialSum.of(snapshots.map { it.salt }),
                confirmedCount = snapshots.size,
            )
        }
    }
}

/** One glass/bottle of water. Append-only; undo tombstones the latest one. */
data class WaterEntry(
    val id: String,
    val date: LocalDate,
    val ml: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

data class DiaryDay(
    val date: LocalDate,
    val entries: List<DiaryEntry>,
    val water: List<WaterEntry>,
    val completed: Boolean,
) {
    val waterMl: Int = water.sumOf { it.ml }
    val totals: DayTotals = DayTotals.of(entries)
}

data class MealSlot(
    val key: String,
    val name: String,
    val sortOrder: Int,
    /** Minutes since midnight, used for reminders; not for [DefaultMealSlot]. */
    val defaultMinute: Int,
    val hidden: Boolean,
)

object MealSlotKeys {
    const val BREAKFAST = "breakfast"
    const val LUNCH = "lunch"
    const val DINNER = "dinner"
    const val SNACK = "snack"
}

private const val MINUTES_PER_HOUR = 60

private fun hm(hour: Int, minute: Int = 0) = hour * MINUTES_PER_HOUR + minute

object DefaultMealSlot {
    /** Default slots in display order. Names are stored data (user-renamable), not UI resources. */
    val defaults: List<MealSlot> =
        listOf(
            MealSlot(MealSlotKeys.BREAKFAST, "Завтрак", 0, hm(8), hidden = false),
            MealSlot(MealSlotKeys.LUNCH, "Обед", 1, hm(13), hidden = false),
            MealSlot(MealSlotKeys.DINNER, "Ужин", 2, hm(19), hidden = false),
            MealSlot(MealSlotKeys.SNACK, "Перекус", 3, hm(16), hidden = false),
        )

    /**
     * Slot key suggested for a local time of day. Boundaries (start inclusive, end exclusive):
     * 04:00-11:00 breakfast, 11:00-15:00 lunch, 15:00-18:00 snack, 18:00-22:00 dinner,
     * 22:00-04:00 snack (late-night eating counts as a snack).
     */
    @Suppress("MagicNumber")
    fun forMinuteOfDay(minuteOfDay: Int): String =
        when (minuteOfDay) {
            in hm(4) until hm(11) -> MealSlotKeys.BREAKFAST
            in hm(11) until hm(15) -> MealSlotKeys.LUNCH
            in hm(18) until hm(22) -> MealSlotKeys.DINNER
            else -> MealSlotKeys.SNACK
        }
}

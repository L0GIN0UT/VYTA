package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import kotlinx.datetime.LocalDate

enum class EntryStatus(
    val dbValue: String,
) {
    DRAFT("draft"),
    RECOGNIZING("recognizing"),
    CONFIRMED("confirmed"),
    ;

    companion object {
        fun fromDb(value: String): EntryStatus = entries.first { it.dbValue == value }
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

/** Day sums over confirmed entries only: drafts and recognizing entries are excluded. */
data class DayTotals(
    val nutrients: Nutrients,
    val confirmedCount: Int,
) {
    companion object {
        fun of(entries: List<DiaryEntry>): DayTotals {
            val confirmed = entries.filter { it.status == EntryStatus.CONFIRMED }
            return DayTotals(
                nutrients = Nutrients.sum(confirmed.mapNotNull { it.snapshot }),
                confirmedCount = confirmed.size,
            )
        }
    }
}

data class DiaryDay(
    val date: LocalDate,
    val entries: List<DiaryEntry>,
    val waterMl: Int,
    val completed: Boolean,
) {
    val totals: DayTotals get() = DayTotals.of(entries)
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

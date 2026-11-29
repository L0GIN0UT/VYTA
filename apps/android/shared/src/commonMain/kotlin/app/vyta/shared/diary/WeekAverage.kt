package app.vyta.shared.diary

import app.vyta.shared.goals.GoalsConfig
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.roundToInt

/** Average daily intake over the last week; [days] is how many days it is based on. */
data class WeekAverage(
    val averageKcal: Int,
    val days: Int,
) {
    companion object {
        const val WINDOW_DAYS = 7

        /** Fewer complete days make a poor "average" (one big day would be most of it), so none is offered. */
        const val MIN_DAYS = 3
    }
}

/**
 * Average of confirmed kcal over the [WeekAverage.WINDOW_DAYS] days ending on a date (inclusive). Only complete
 * days count, by the same rule the adaptive TDEE uses ([GoalsConfig.completeDayMinKcal]): a day that was barely
 * logged is a day the user did not track, and counting it as a low-intake day would flatter or distort the week.
 * Drafts are never included. Null when fewer than [WeekAverage.MIN_DAYS] days qualify.
 */
class ComputeWeekAverage(
    private val diary: DiaryRepository,
    private val config: GoalsConfig = GoalsConfig(),
) {
    suspend operator fun invoke(endDate: LocalDate): WeekAverage? {
        val totals =
            (0 until WeekAverage.WINDOW_DAYS)
                .map { endDate.minus(it, DateTimeUnit.DAY) }
                .map { DayTotals.of(diary.entries(it)).kcal }
                .filter { it >= config.completeDayMinKcal }
        return if (totals.size < WeekAverage.MIN_DAYS) null else WeekAverage(totals.average().roundToInt(), totals.size)
    }
}

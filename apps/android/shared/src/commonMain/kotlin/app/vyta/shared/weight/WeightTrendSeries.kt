package app.vyta.shared.weight

import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.TrendPoint
import app.vyta.shared.goals.WeighIn
import app.vyta.shared.goals.WeightTrend
import kotlinx.datetime.LocalDate

/** A weigh-in together with the EMA trend value on its day. */
data class WeightPoint(
    val date: LocalDate,
    val weightKg: Double,
    val trendKg: Double,
)

/**
 * The single place that turns stored weigh-ins into the trend line (spec 3.4: "Линия тренда совпадает с расчётом
 * домена"): charts and the adaptive TDEE both go through [WeightTrend.compute] with the smoothing constant of
 * [GoalsConfig.trendAlpha] (0.1, as in John Walker's "The Hacker's Diet" exponentially smoothed weight).
 */
object WeightTrendSeries {
    fun of(entries: List<WeightEntry>, alpha: Double = GoalsConfig().trendAlpha): List<WeightPoint> {
        val byDay = entries.associateBy { it.date.epochDay() }
        return WeightTrend
            .compute(entries.map { it.toWeighIn() }, alpha)
            .map { point -> point.toWeightPoint(byDay.getValue(point.day)) }
    }
}

internal fun WeightEntry.toWeighIn() = WeighIn(date.epochDay(), 0, weightKg)

private fun TrendPoint.toWeightPoint(entry: WeightEntry) = WeightPoint(entry.date, entry.weightKg, trendKg)

/** Day index the goals domain works with; any plausible date fits an Int. */
internal fun LocalDate.epochDay(): Int = toEpochDays().toInt()

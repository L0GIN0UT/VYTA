package app.vyta.shared.presentation.progress

import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.WeightEntry
import app.vyta.shared.weight.WeightPoint
import app.vyta.shared.weight.WeightTrendSeries
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.round
import kotlin.math.roundToInt

private const val TENTH = 10.0

/** "All time" covers at least a quarter, so it is never shorter than the 90-day view. */
private const val ALL_MIN_DAYS = 90

/** First day of the intake chart of [range]; all time starts at the first weigh-in or plan, at least a quarter back. */
internal fun intakeWindowStart(
    range: ProgressRange,
    today: LocalDate,
    entries: List<WeightEntry>,
    plans: List<SavedPlan>,
): LocalDate {
    val days = range.days
    if (days != null) return today.minus(DatePeriod(days = days - 1))
    val quarter = today.minus(DatePeriod(days = ALL_MIN_DAYS - 1))
    val earliest = listOfNotNull(entries.firstOrNull()?.date, plans.firstOrNull()?.validFrom).minOrNull()
    return if (earliest == null) quarter else minOf(earliest, quarter)
}

/** Pure assembly of the progress screen content from local data; the view model only feeds it. */
internal object ProgressBuilder {
    fun weight(
        range: ProgressRange,
        today: LocalDate,
        entries: List<WeightEntry>,
        targetKg: Double?,
        profileWeightKg: Double?,
    ): WeightChartUi {
        // The trend comes from the FULL history and is only sliced to the period afterwards.
        val full = WeightTrendSeries.of(entries)
        if (full.isEmpty()) return WeightChartUi.Empty(profileWeightKg)
        val from = range.days?.let { today.minus(DatePeriod(days = it - 1)) }
        val points = if (from == null) full else full.filter { it.date >= from }
        return when (points.size) {
            0 -> WeightChartUi.OutOfRange(full.last())
            1 -> single(points.first(), targetKg)
            else -> series(points, targetKg)
        }
    }

    private fun single(point: WeightPoint, targetKg: Double?): WeightChartUi {
        val (target, ticks) = axis(listOf(point), targetKg)
        return WeightChartUi.Single(point, target, ticks)
    }

    private fun series(points: List<WeightPoint>, targetKg: Double?): WeightChartUi {
        val split = ChartMath.splitRuns(points)
        val (target, ticks) = axis(points, targetKg)
        val values = points.flatMap { listOf(it.weightKg, it.trendKg) }
        return WeightChartUi.Series(
            points = points,
            runs = split.runs,
            gaps = split.gaps,
            change = ChartMath.changeInCurrentRun(split.runs.lastOrNull()),
            ticks = ticks,
            target = target,
            latest = points.last(),
            minKg = values.min(),
            maxKg = values.max(),
        )
    }

    private fun axis(points: List<WeightPoint>, targetKg: Double?): Pair<WeightTargetUi?, Ticks> {
        val values = points.flatMap { listOf(it.weightKg, it.trendKg) }
        val low = values.min()
        val high = values.max()
        val placement = targetKg?.let { ChartMath.targetPlacement(it, low, high) }
        val ticks =
            when (placement) {
                is TargetPlacement.Line -> ChartMath.niceTicks(placement.axisMinKg, placement.axisMaxKg)
                else -> ChartMath.niceTicks(low, high)
            }
        return (if (targetKg != null && placement != null) WeightTargetUi(targetKg, placement) else null) to ticks
    }

    fun intake(
        range: ProgressRange,
        days: List<DayIntake>,
        normKcal: Int?,
    ): IntakeChartUi {
        if (days.none { it.eatenKcal != null }) return IntakeChartUi.Empty
        // Finished days with food only: today is still being filled in, an implausible day is a data error.
        val logged = days.filter { it.eatenKcal != null && !it.outlier && !it.isToday }
        val avg = if (logged.isEmpty()) null else logged.sumOf { it.eatenKcal ?: 0.0 } / logged.size
        return if (range.weeklyIntake) {
            val weeks = ChartMath.weeklyAggregate(days)
            IntakeChartUi.Weekly(
                weeks,
                ChartMath.intakeAxis(weeks.map { it.avgKcal?.roundToInt() }, normKcal),
                normKcal,
                avg,
                logged.size,
            )
        } else {
            IntakeChartUi.Daily(
                days,
                ChartMath.intakeAxis(days.map { it.eatenKcal?.roundToInt() }, normKcal),
                normKcal,
                avg,
                logged.size,
            )
        }
    }

    fun history(entries: List<WeightEntry>): HistoryUi {
        val rows =
            entries
                .mapIndexed { i, entry ->
                    HistoryRow(
                        entry.date,
                        entry.weightKg,
                        entries.getOrNull(i - 1)?.let { diff(entry.weightKg, it.weightKg) },
                    )
                }.takeLast(HistoryUi.PREVIEW_ROWS)
                .asReversed()
        return HistoryUi(rows, entries.size)
    }

    private fun diff(now: Double, before: Double): Double = round((now - before) * TENTH) / TENTH
}

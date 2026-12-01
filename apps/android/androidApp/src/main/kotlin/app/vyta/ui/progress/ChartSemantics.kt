package app.vyta.ui.progress

import android.content.res.Resources
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.TargetPlacement
import app.vyta.shared.presentation.progress.TrendChange
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.ui.profile.formatWeight
import kotlin.math.abs
import kotlin.math.roundToInt

/** "за 30 дней" / "за всё время": the period as the change line and the spoken summary name it. */
internal fun Resources.periodSpoken(range: ProgressRange): String =
    getString(
        when (range) {
            ProgressRange.WEEK -> R.string.progress_range_week_spoken
            ProgressRange.MONTH -> R.string.progress_range_month_spoken
            ProgressRange.QUARTER -> R.string.progress_range_quarter_spoken
            ProgressRange.ALL -> R.string.progress_range_all_spoken
        },
    )

/**
 * The change of the trend as one line: "−0,3 кг за 30 дней"; after a break it counts from where the current run
 * started ("−0,3 кг с 24 нояб"), and a run of one weigh-in says the trend starts anew.
 */
internal fun Resources.changeText(
    change: TrendChange,
    range: ProgressRange,
    hasGaps: Boolean,
): String? =
    when (change) {
        TrendChange.None -> {
            null
        }

        is TrendChange.Restarted -> {
            getString(R.string.progress_change_restarted, shortDate(change.since))
        }

        is TrendChange.Since -> {
            val delta = signedWeight(change.deltaKg)
            val days = range.days
            when {
                hasGaps -> {
                    getString(R.string.progress_change_since, delta, shortDate(change.since))
                }

                days == null -> {
                    getString(R.string.progress_change_all_time, delta)
                }

                else -> {
                    getString(
                        R.string.progress_change_over_days,
                        delta,
                        getQuantityString(R.plurals.progress_period_days, days, days),
                    )
                }
            }
        }
    }

private fun Resources.targetSpoken(chart: WeightChartUi): String {
    val target =
        when (chart) {
            is WeightChartUi.Series -> chart.target
            is WeightChartUi.Single -> chart.target
            else -> null
        }
    return if (target != null && target.placement is TargetPlacement.Line) {
        getString(R.string.progress_chart_spoken_target, formatWeight(target.kg))
    } else {
        ""
    }
}

/** What a screen reader says for the weight chart: the numbers of the picture, then where to find the rest. */
internal fun Resources.weightChartSummary(chart: WeightChartUi, range: ProgressRange): String =
    when (chart) {
        is WeightChartUi.Series -> {
            val change = changeText(chart.change, range, chart.gaps.isNotEmpty())?.let { ", $it" }.orEmpty()
            getString(
                R.string.progress_weight_chart_spoken,
                periodSpoken(range),
                formatWeight(chart.latest.trendKg),
                change,
                getQuantityString(R.plurals.progress_weigh_in_count, chart.points.size, chart.points.size),
                targetSpoken(chart),
            )
        }

        is WeightChartUi.Single -> {
            getString(
                R.string.progress_weight_chart_single_spoken,
                formatWeight(chart.point.weightKg),
                targetSpoken(chart),
            )
        }

        is WeightChartUi.Empty, is WeightChartUi.OutOfRange -> {
            ""
        }
    }

/** The averages the intake block prints, computed once for the header line and for the spoken summary. */
internal class IntakeFigures(
    val avgKcal: Int,
    val completeDays: Int,
    val totalDays: Int,
    val avgNormKcal: Int?,
    val currentNormKcal: Int?,
) {
    /** True when today's norm differs from the average one, so the line names both. */
    val normChanged: Boolean
        get() =
            avgNormKcal != null && currentNormKcal != null &&
                abs(avgNormKcal - currentNormKcal) >= NORM_ROUNDING_KCAL
}

private const val NORM_ROUNDING_KCAL = 10

/**
 * Daily: the mean of the finished days with food (today is not finished, an implausible day is a data error), as the
 * board's footnote says. Weekly: the figures the view model computed over the period.
 */
internal fun IntakeChartUi.figures(totalDaysInPeriod: Int): IntakeFigures =
    when (this) {
        is IntakeChartUi.Daily -> {
            val complete = days.filter { it.eatenKcal != null && !it.isToday && !it.outlier }
            IntakeFigures(
                avgKcal =
                    if (complete.isEmpty()) {
                        0
                    } else {
                        (
                            complete.sumOf { it.eatenKcal ?: 0 }.toDouble() /
                                complete.size
                        ).roundToInt()
                    },
                completeDays = complete.size,
                totalDays = days.size,
                avgNormKcal = complete.mapNotNull { it.targetKcal }.averageOrNull()?.roundToTen(),
                currentNormKcal = normKcal,
            )
        }

        is IntakeChartUi.Weekly -> {
            IntakeFigures(
                avgKcal = avgKcal,
                completeDays = loggedDays,
                totalDays = totalDaysInPeriod,
                avgNormKcal = weeks.mapNotNull { it.targetKcal }.averageOrNull()?.roundToTen(),
                currentNormKcal = normKcal,
            )
        }

        IntakeChartUi.Empty -> {
            IntakeFigures(0, 0, 0, null, null)
        }
    }

private fun List<Int>.averageOrNull(): Double? = if (isEmpty()) null else sum().toDouble() / size

private const val ROUND_TO = 10

private fun Double.roundToTen(): Int = (this / ROUND_TO).roundToInt() * ROUND_TO

internal fun Resources.intakeChartSummary(figures: IntakeFigures, weekly: Boolean): String {
    val avg = NumberFormat.integer(figures.avgKcal)
    val norm = figures.currentNormKcal
    return when {
        norm == null -> getString(R.string.progress_intake_spoken_no_norm, avg)
        weekly -> getString(R.string.progress_intake_spoken_weekly, avg, NumberFormat.integer(norm))
        else -> getString(R.string.progress_intake_spoken_daily, avg, NumberFormat.integer(norm))
    }
}

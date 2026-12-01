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

/**
 * What the intake block prints. The mean and the number of days come from the view model (finished days with food;
 * today and implausible days are left out); [avgKcal] is null when there is no such day. The norm figures are the mean
 * of the norms of those days and the norm in force now.
 */
internal class IntakeFigures(
    val avgKcal: Double?,
    val daysWithFood: Int,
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
private const val ROUND_TO = 10

internal fun IntakeChartUi.figures(totalDaysInPeriod: Int): IntakeFigures =
    when (this) {
        is IntakeChartUi.Daily -> {
            val counted = days.filter { it.eatenKcal != null && !it.isToday && !it.outlier }
            IntakeFigures(avgKcal, loggedDays, days.size, counted.mapNotNull { it.targetKcal }.meanToTen(), normKcal)
        }

        is IntakeChartUi.Weekly -> {
            IntakeFigures(
                avgKcal,
                loggedDays,
                totalDaysInPeriod,
                weeks.mapNotNull { it.targetKcal }.meanToTen(),
                normKcal,
            )
        }

        IntakeChartUi.Empty -> {
            IntakeFigures(null, 0, 0, null, null)
        }
    }

private fun List<Int>.meanToTen(): Int? =
    if (isEmpty()) {
        null
    } else {
        (sum().toDouble() / size / ROUND_TO).roundToInt() *
            ROUND_TO
    }

internal fun Resources.intakeChartSummary(figures: IntakeFigures, weekly: Boolean): String {
    val avg =
        figures.avgKcal?.let { NumberFormat.integer(it.roundToInt()) }
            ?: return getString(R.string.progress_intake_spoken_none)
    val norm = figures.currentNormKcal
    return when {
        norm == null -> getString(R.string.progress_intake_spoken_no_norm, avg)
        weekly -> getString(R.string.progress_intake_spoken_weekly, avg, NumberFormat.integer(norm))
        else -> getString(R.string.progress_intake_spoken_daily, avg, NumberFormat.integer(norm))
    }
}

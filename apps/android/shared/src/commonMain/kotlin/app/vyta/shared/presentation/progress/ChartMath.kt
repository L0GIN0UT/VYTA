package app.vyta.shared.presentation.progress

import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.WeightPoint
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

/** Gridlines of a value axis: [min]..[max] in steps of [step] (all multiples of it). */
data class Ticks(
    val min: Double,
    val max: Double,
    val step: Double,
) {
    val values: List<Double>
        get() {
            val count = ((max - min) / step).roundToInt()
            return (0..count).map { (min + it * step).roundToMilli() }
        }
}

/**
 * A stretch without weigh-ins longer than the allowed gap; the trend line is not drawn across it. [from] and [to] are
 * the weigh-ins on either side; [days] counts the days WITHOUT a weigh-in strictly between them (a weigh-in on the 12th
 * and the next on the 20th leave 7), which is the number the "перерыв N дней" chip prints.
 */
data class WeightGap(
    val from: LocalDate,
    val to: LocalDate,
    val days: Int,
)

data class RunSplit(
    val runs: List<List<WeightPoint>>,
    val gaps: List<WeightGap>,
)

/** The "change" line of the weight chart, counted inside the current weighing run only. */
sealed interface TrendChange {
    data object None : TrendChange

    /** The trend moved by [deltaKg] (0,1 kg precision) since [since], the first weigh-in of the run. */
    data class Since(
        val deltaKg: Double,
        val since: LocalDate,
    ) : TrendChange

    /** The run has one weigh-in: the trend starts anew from [since]. */
    data class Restarted(
        val since: LocalDate,
    ) : TrendChange
}

/** One bar of the weekly intake chart: the mean of the logged days of the ISO week inside the shown range. */
data class WeekBar(
    val weekStart: LocalDate,
    val avgKcal: Double?,
    val daysLogged: Int,
    val targetKcal: Int?,
    val isCurrent: Boolean,
)

/** A day whose bar is cut at the top of the axis; [labelled] ones get their true value printed. */
data class ClippedBar(
    val index: Int,
    val valueKcal: Int,
    val labelled: Boolean,
)

data class IntakeAxis(
    val yMaxKcal: Int,
    val ticks: List<Int>,
    val clipped: List<ClippedBar>,
)

/** How the goal weight shows on the weight chart. */
sealed interface TargetPlacement {
    /** Drawn as a line; the axis must reach it, so [axisMinKg]..[axisMaxKg] cover the data and the target. */
    data class Line(
        val axisMinKg: Double,
        val axisMaxKg: Double,
    ) : TargetPlacement

    /** Too far from the range: a small marker on the edge (below or [above]) instead of a stretched axis. */
    data class Edge(
        val above: Boolean,
    ) : TargetPlacement
}

/**
 * Pure maths behind the progress charts (docs/product-spec.md 3.4); nothing here knows about drawing or text.
 */
object ChartMath {
    /** Weigh-ins further apart than this start a new run (same value as the adaptive-TDEE warm-up rule). */
    const val MAX_GAP_DAYS = 7

    /** A weight axis spans at least this much, so a flat trend does not look like a cliff. */
    const val WEIGHT_MIN_SPAN_KG = 2.0

    /** More days than this are shown as weekly averages (owner decision 1: 90 days and "all"). */
    const val WEEKLY_AFTER_DAYS = 31

    /** At most this many gridlines on a value axis. */
    private const val MAX_TICKS = 5

    /** Intake axis top is rounded up to this step. */
    private const val INTAKE_ROUND_KCAL = 500
    private const val INTAKE_MIN_TOP_KCAL = 500
    private const val INTAKE_WIDE_STEP_AFTER_KCAL = 3000
    private const val INTAKE_NARROW_STEP_KCAL = 500
    private const val INTAKE_WIDE_STEP_KCAL = 1000

    /** Headroom above the tallest ordinary bar or the norm. */
    private const val INTAKE_HEADROOM = 1.1

    /** A day above this multiple of the 95th percentile is clipped instead of stretching the axis. */
    private const val OUTLIER_FACTOR = 2.0
    private const val OUTLIER_PERCENTILE = 0.95
    private const val MAX_OUTLIER_LABELS = 2

    /** A target within this share of the visible range (from either edge) is drawn as a line. */
    private const val TARGET_NEAR_SHARE = 0.25

    private const val DAYS_IN_WEEK = 7
    private const val TENTH = 10.0

    private val STEPS = listOf(0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0)

    /**
     * Gridlines for a value axis covering [min]..[max]. A narrower range is first widened to [minSpan] around its
     * centre. The step is the smallest "nice" one that keeps the ticks to at most five; the ends are rounded outwards
     * to it, so for a body weight the axis never starts from zero.
     */
    fun niceTicks(
        min: Double,
        max: Double,
        minSpan: Double = WEIGHT_MIN_SPAN_KG,
    ): Ticks {
        val centre = (min + max) / 2.0
        val low = if (max - min < minSpan) centre - minSpan / 2.0 else min
        val high = if (max - min < minSpan) centre + minSpan / 2.0 else max
        val step =
            STEPS.firstOrNull { ceil(high / it) - floor(low / it) <= MAX_TICKS - 1 } ?: STEPS.last()
        return Ticks(floor(low / step) * step, ceil(high / step) * step, step)
    }

    /** Splits [points] (oldest first) into runs at gaps over [maxGapDays]; each gap is listed with its length. */
    fun splitRuns(points: List<WeightPoint>, maxGapDays: Int = MAX_GAP_DAYS): RunSplit {
        if (points.isEmpty()) return RunSplit(emptyList(), emptyList())
        val runs = mutableListOf<MutableList<WeightPoint>>(mutableListOf(points.first()))
        val gaps = mutableListOf<WeightGap>()
        for (i in 1 until points.size) {
            val days = points[i - 1].date.daysUntil(points[i].date)
            if (days > maxGapDays) {
                gaps += WeightGap(points[i - 1].date, points[i].date, days - 1)
                runs += mutableListOf<WeightPoint>()
            }
            runs.last() += points[i]
        }
        return RunSplit(runs, gaps)
    }

    /** The trend change over [run] (the last run), to 0,1 kg; a one-point run restarts the trend. */
    fun changeInCurrentRun(run: List<WeightPoint>?): TrendChange =
        when {
            run.isNullOrEmpty() -> {
                TrendChange.None
            }

            run.size == 1 -> {
                TrendChange.Restarted(run.first().date)
            }

            else -> {
                TrendChange.Since(
                    round((run.last().trendKg - run.first().trendKg) * TENTH) / TENTH,
                    run.first().date,
                )
            }
        }

    /**
     * Weekly means for ranges over [WEEKLY_AFTER_DAYS] days. Weeks start on Monday; only finished days with food count
     * (today is left out), and an implausible day (data error) is left out so one wrong entry cannot lift a whole bar.
     * The target is the norm in
     * force on the last day of the week that has one.
     */
    fun weeklyAggregate(days: List<DayIntake>): List<WeekBar> =
        days
            .groupBy { weekStart(it.date) }
            .map { (start, week) ->
                val usable = week.filter { it.eatenKcal != null && !it.outlier }
                // Today is not finished: it stays out of the mean. When it is all the week has, it is drawn as it is
                // (the bar is outlined as "in progress"), so the current week is never an empty slot.
                val counted = usable.filter { !it.isToday }.ifEmpty { usable }
                val logged = counted.mapNotNull { it.eatenKcal }
                WeekBar(
                    weekStart = start,
                    avgKcal = if (logged.isEmpty()) null else logged.sum() / logged.size,
                    daysLogged = logged.size,
                    targetKcal = week.lastOrNull { it.targetKcal != null }?.targetKcal,
                    isCurrent = week.any { it.isToday },
                )
            }.sortedBy { it.weekStart }

    /**
     * The top of the intake axis and the days to clip. Top = max(norm, tallest ordinary day) x 1.1 rounded up to 500
     * kcal. A day above twice the 95th percentile is not ordinary: it is cut at the top (when it would exceed it) and
     * only the two largest are labelled with their real value.
     */
    fun intakeAxis(values: List<Int?>, normKcal: Int?): IntakeAxis {
        val logged = values.filterNotNull().sorted()
        val threshold = if (logged.isEmpty()) Double.MAX_VALUE else OUTLIER_FACTOR * percentile(logged)
        val ordinaryMax = logged.filter { it <= threshold }.maxOrNull() ?: 0
        val base = max(normKcal ?: 0, ordinaryMax) * INTAKE_HEADROOM
        val top = max(INTAKE_MIN_TOP_KCAL, (ceil(base / INTAKE_ROUND_KCAL) * INTAKE_ROUND_KCAL).toInt())
        val over =
            values
                .mapIndexedNotNull { index, kcal ->
                    if (kcal != null && kcal > threshold && kcal > top) index to kcal else null
                }.sortedByDescending { it.second }
        val clipped =
            over
                .mapIndexed { rank, (index, kcal) -> ClippedBar(index, kcal, labelled = rank < MAX_OUTLIER_LABELS) }
                .sortedBy { it.index }
        val step = if (top <= INTAKE_WIDE_STEP_AFTER_KCAL) INTAKE_NARROW_STEP_KCAL else INTAKE_WIDE_STEP_KCAL
        return IntakeAxis(top, (0..top step step).toList(), clipped)
    }

    /**
     * A goal weight within a quarter of the visible range (at least [WEIGHT_MIN_SPAN_KG]) of the data is drawn as a
     * line and the axis stretches to it; a farther one is an edge marker, so one distant goal cannot flatten the chart.
     */
    fun targetPlacement(
        targetKg: Double,
        dataMinKg: Double,
        dataMaxKg: Double,
    ): TargetPlacement {
        val range = max(dataMaxKg - dataMinKg, WEIGHT_MIN_SPAN_KG)
        val near = TARGET_NEAR_SHARE * range
        return if (targetKg >= dataMinKg - near && targetKg <= dataMaxKg + near) {
            TargetPlacement.Line(min(dataMinKg, targetKg), max(dataMaxKg, targetKg))
        } else {
            TargetPlacement.Edge(above = targetKg > dataMaxKg)
        }
    }

    /** Nearest-rank percentile of an ascending, non-empty list. */
    private fun percentile(sorted: List<Int>): Double {
        val rank = ceil(OUTLIER_PERCENTILE * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1].toDouble()
    }

    private fun weekStart(date: LocalDate): LocalDate =
        date.minus(DatePeriod(days = (date.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal + DAYS_IN_WEEK) % DAYS_IN_WEEK))
}

private const val MILLI = 1000.0

private fun Double.roundToMilli(): Double = round(this * MILLI) / MILLI

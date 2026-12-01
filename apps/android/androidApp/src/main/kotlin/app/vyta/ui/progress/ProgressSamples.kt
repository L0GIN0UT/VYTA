@file:Suppress("MagicNumber", "TooManyFunctions", "LongParameterList") // sample data is literal by nature

package app.vyta.ui.progress

import app.vyta.shared.presentation.progress.ChartMath
import app.vyta.shared.presentation.progress.HistoryRow
import app.vyta.shared.presentation.progress.HistoryUi
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.shared.presentation.progress.TableState
import app.vyta.shared.presentation.progress.TargetPlacement
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.shared.presentation.progress.WeightTargetUi
import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.WeightEntry
import app.vyta.shared.weight.WeightPoint
import app.vyta.shared.weight.WeightTrendSeries
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.roundToInt

/**
 * Data of previews and of the screen tests: a believable cut over a few months with a trend, noise, some days
 * without food and a norm that changed once. Built from the same maths the view model uses, so a preview shows what
 * the screen would.
 */
internal object ProgressSamples {
    val today: LocalDate = LocalDate(2026, 12, 1)
    private const val TARGET_KG = 78.0

    fun day(daysAgo: Int): LocalDate = today.minus(DatePeriod(days = daysAgo))

    /** Weigh-ins, oldest first: every other day this month, rarer before. Raw values wobble around a slow descent. */
    fun entries(count: Int = 120, skipGapDays: IntRange? = null): List<WeightEntry> =
        (count downTo 0)
            .filter { ago -> hasWeighIn(ago) && (skipGapDays == null || ago !in skipGapDays) }
            .map { ago ->
                val base = 80.4 + ago * 0.04
                val noise = (((ago * 37 + 11) % 9) - 4) * 0.11
                WeightEntry(day(ago), kotlin.math.round((base + noise) * 10) / 10, 0L, 0L)
            }

    private fun hasWeighIn(ago: Int): Boolean =
        when {
            ago <= 14 -> ago % 2 == 0 || ago == 1
            ago <= 30 -> (ago * 7 + 3) % 10 < 7
            else -> (ago * 7 + 3) % 10 < 4
        }

    fun points(entries: List<WeightEntry> = entries()): List<WeightPoint> = WeightTrendSeries.of(entries)

    fun series(points: List<WeightPoint>, targetKg: Double? = TARGET_KG): WeightChartUi {
        val split = ChartMath.splitRuns(points)
        val values = points.flatMap { listOf(it.weightKg, it.trendKg) }
        val placement = targetKg?.let { ChartMath.targetPlacement(it, values.min(), values.max()) }
        val ticks =
            when (placement) {
                is TargetPlacement.Line -> {
                    ChartMath.niceTicks(placement.axisMinKg, placement.axisMaxKg)
                }

                else -> {
                    ChartMath.niceTicks(values.min(), values.max())
                }
            }
        val target = if (targetKg != null && placement != null) WeightTargetUi(targetKg, placement) else null
        return when (points.size) {
            1 -> {
                WeightChartUi.Single(points.first(), target, ticks)
            }

            else -> {
                WeightChartUi.Series(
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
        }
    }

    /** The weigh-ins of the last [days] days with the trend of the whole history, as the view model slices it. */
    fun weightIn(
        range: ProgressRange,
        entries: List<WeightEntry> = entries(),
        targetKg: Double? = TARGET_KG,
    ): WeightChartUi {
        val full = points(entries)
        val from = range.days?.let { today.minus(DatePeriod(days = it - 1)) }
        val sliced = if (from == null) full else full.filter { it.date >= from }
        return series(sliced, targetKg)
    }

    /** One entry per day of the period; roughly every third evening is missing, today is partly logged. */
    fun intakeDays(days: Int, outlierAt: Int? = null): List<DayIntake> =
        (days - 1 downTo 0).map { ago ->
            val date = day(ago)
            val missing = ago > 0 && (ago * 5 + 2) % 6 == 0
            val kcal =
                when {
                    ago == outlierAt -> 12_480.0
                    ago == 0 -> 640.0
                    missing -> null
                    else -> 1_900.0 + (ago * 53 % 11) * 45
                }
            DayIntake(
                date = date,
                eatenKcal = kcal,
                targetKcal = if (ago >= 8) 2_350 else 2_200,
                completed = ago > 0 && kcal != null,
                isToday = ago == 0,
                outlier = ago == outlierAt,
            )
        }

    private fun mean(days: List<DayIntake>): Double? {
        val logged = days.filter { it.eatenKcal != null && !it.outlier && !it.isToday }
        return if (logged.isEmpty()) null else logged.sumOf { it.eatenKcal ?: 0.0 } / logged.size
    }

    private fun countedDays(days: List<DayIntake>) = days.count { it.eatenKcal != null && !it.outlier && !it.isToday }

    fun dailyIntake(days: List<DayIntake> = intakeDays(30)): IntakeChartUi =
        IntakeChartUi.Daily(
            days,
            ChartMath.intakeAxis(days.map { it.eatenKcal?.roundToInt() }, 2_200),
            2_200,
            mean(days),
            countedDays(days),
        )

    fun weeklyIntake(days: List<DayIntake> = intakeDays(90)): IntakeChartUi {
        val weeks = ChartMath.weeklyAggregate(days)
        return IntakeChartUi.Weekly(
            weeks,
            ChartMath.intakeAxis(weeks.map { it.avgKcal?.roundToInt() }, 2_200),
            2_200,
            mean(days),
            countedDays(days),
        )
    }

    fun history(entries: List<WeightEntry> = entries()): HistoryUi {
        val rows =
            entries
                .mapIndexed { i, e ->
                    HistoryRow(
                        e.date,
                        e.weightKg,
                        entries.getOrNull(i - 1)?.let {
                            kotlin.math.round((e.weightKg - it.weightKg) * 10) /
                                10
                        },
                    )
                }.takeLast(HistoryUi.PREVIEW_ROWS)
                .asReversed()
        return HistoryUi(rows, entries.size)
    }

    fun state(
        range: ProgressRange = ProgressRange.MONTH,
        weight: WeightChartUi = weightIn(range),
        intake: IntakeChartUi = if (range.weeklyIntake) weeklyIntake() else dailyIntake(),
        history: HistoryUi = history(),
        weightTable: TableState = TableState(),
        intakeTable: TableState = TableState(),
    ) = ProgressUiState(
        loading = false,
        range = range,
        contentRange = range,
        today = today,
        weight = weight,
        intake = intake,
        history = history,
        weightTable = weightTable,
        intakeTable = intakeTable,
    )
}

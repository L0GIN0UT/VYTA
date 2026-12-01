package app.vyta.shared.presentation.progress

import app.vyta.shared.weight.DayIntake
import app.vyta.shared.weight.WeightPoint
import kotlinx.datetime.LocalDate

private const val WEEK_DAYS = 7
private const val MONTH_DAYS = 30
private const val QUARTER_DAYS = 90

/** The period segment of the progress screen. [days] is null for "all time". */
enum class ProgressRange(
    val days: Int?,
) {
    WEEK(WEEK_DAYS),
    MONTH(MONTH_DAYS),
    QUARTER(QUARTER_DAYS),
    ALL(null),
    ;

    /** Intake bars are weekly means for any period over a month (owner decision 1); weigh-in dots stay daily. */
    val weeklyIntake: Boolean get() = days == null || days > ChartMath.WEEKLY_AFTER_DAYS

    companion object {
        val DEFAULT = MONTH
    }
}

/** The goal weight as the weight chart shows it. */
data class WeightTargetUi(
    val kg: Double,
    val placement: TargetPlacement,
)

sealed interface WeightChartUi {
    /** Nothing weighed yet: the sheet is offered with the profile weight [profileWeightKg] as a suggestion only. */
    data class Empty(
        val profileWeightKg: Double?,
    ) : WeightChartUi

    /** Weigh-ins exist, but none inside the chosen period; [latest] is the most recent one. */
    data class OutOfRange(
        val latest: WeightPoint,
    ) : WeightChartUi

    /** One weigh-in in the period: a dot, no line yet. */
    data class Single(
        val point: WeightPoint,
        val target: WeightTargetUi?,
        val ticks: Ticks,
    ) : WeightChartUi

    /**
     * Weigh-ins of the period with their trend values, which are those of the FULL history (never recomputed from the
     * period start). [runs] are split at gaps; the trend line is drawn per run only. [change] counts in the last run.
     */
    data class Series(
        val points: List<WeightPoint>,
        val runs: List<List<WeightPoint>>,
        val gaps: List<WeightGap>,
        val change: TrendChange,
        val ticks: Ticks,
        val target: WeightTargetUi?,
        val latest: WeightPoint,
        val minKg: Double,
        val maxKg: Double,
    ) : WeightChartUi {
        /** The table alternative: newest first. */
        val tableRows: List<WeightPoint> get() = points.asReversed()
    }
}

sealed interface IntakeChartUi {
    /** No confirmed food in the period. */
    data object Empty : IntakeChartUi

    /**
     * Daily bars (7 and 30 days). [avgKcal] is the mean of the finished days with food (today is in progress, an
     * implausible day is a data error), [loggedDays] their number; null when there is no such day.
     */
    data class Daily(
        val days: List<DayIntake>,
        val axis: IntakeAxis,
        val normKcal: Int?,
        val avgKcal: Double?,
        val loggedDays: Int,
    ) : IntakeChartUi {
        val tableRows: List<DayIntake> get() = days.filter { it.eatenKcal != null }.asReversed()
    }

    /** Weekly means (90 days and all time); the current week is flagged on its bar. */
    data class Weekly(
        val weeks: List<WeekBar>,
        val axis: IntakeAxis,
        val normKcal: Int?,
        val avgKcal: Double?,
        val loggedDays: Int,
    ) : IntakeChartUi {
        val tableRows: List<WeekBar> get() = weeks.filter { it.avgKcal != null }.asReversed()
    }
}

data class HistoryRow(
    val date: LocalDate,
    val weightKg: Double,
    /** Change from the previous weigh-in, null for the first one. */
    val deltaKg: Double?,
)

/** The latest weigh-ins; the "all weigh-ins" row exists only when there are more than [PREVIEW_ROWS]. */
data class HistoryUi(
    val rows: List<HistoryRow> = emptyList(),
    val total: Int = 0,
) {
    val showAllRow: Boolean get() = total > PREVIEW_ROWS

    companion object {
        const val PREVIEW_ROWS = 5
    }
}

/** The two charts that have a table alternative; each card toggles and expands its own. */
enum class ProgressTable { WEIGHT, INTAKE }

/** One card's table: [shown] swaps its chart for the table, [expanded] shows all rows instead of the first few. */
data class TableState(
    val shown: Boolean = false,
    val expanded: Boolean = false,
)

/**
 * Everything the progress screen shows below the norm card. [range] is the segment the user chose;
 * [contentRange] is the period the charts and numbers were built for. The two differ for a moment after a change of
 * period (the content is rebuilt off the main thread), so everything that draws or speaks the data uses
 * [contentRange], and only the segment control uses [range].
 */
data class ProgressUiState(
    val loading: Boolean = true,
    val range: ProgressRange = ProgressRange.DEFAULT,
    val contentRange: ProgressRange = ProgressRange.DEFAULT,
    val today: LocalDate,
    val weight: WeightChartUi = WeightChartUi.Empty(null),
    val intake: IntakeChartUi = IntakeChartUi.Empty,
    val history: HistoryUi = HistoryUi(),
    val weightTable: TableState = TableState(),
    val intakeTable: TableState = TableState(),
) {
    fun table(table: ProgressTable): TableState =
        when (table) {
            ProgressTable.WEIGHT -> weightTable
            ProgressTable.INTAKE -> intakeTable
        }

    companion object {
        const val TABLE_PREVIEW_ROWS = 6
    }
}

/** A deleted weigh-in that can be brought back exactly as it was. */
data class WeighInUndo(
    val date: LocalDate,
    val weightKg: Double,
)

sealed interface ProgressEvent {
    data class SelectRange(
        val range: ProgressRange,
    ) : ProgressEvent

    /** Open the weigh-in sheet for [date] (null means today). */
    data class OpenWeighIn(
        val date: LocalDate?,
    ) : ProgressEvent

    /** "Показать таблицей" / "Показать графиком" on one card. */
    data class ToggleTable(
        val table: ProgressTable,
    ) : ProgressEvent

    /** "Свернуть": back from all rows to the first few. */
    data class CollapseTable(
        val table: ProgressTable,
    ) : ProgressEvent

    data class ExpandTable(
        val table: ProgressTable,
    ) : ProgressEvent
}

sealed interface ProgressEffect {
    data class ShowWeighIn(
        val date: LocalDate?,
    ) : ProgressEffect
}

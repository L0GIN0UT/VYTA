package app.vyta.ui.progress

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressTable
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.shared.presentation.progress.TableState
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlin.math.roundToInt

private const val FADE_MILLIS = 180

/** From this font scale the weekday leaves the date column: it would wrap. */
private const val NO_WEEKDAY_FONT_SCALE = 1.5f
private const val DATE_WEIGHT = 1.4f
private const val VALUE_WEIGHT = 1f
private const val WEEK_LAST_DAY = 6

/**
 * Cross-fades between periods (and chart and table): one view replaces the other, nothing morphs from daily bars to
 * weekly ones. With "Remove animations" the swap is instant.
 */
@Composable
internal fun <T> PeriodFade(target: T, content: @Composable (T) -> Unit) {
    val reduce = LocalReduceMotion.current
    Crossfade(
        targetState = target,
        animationSpec = if (reduce) snap() else tween(FADE_MILLIS),
        label = "period",
    ) { content(it) }
}

/**
 * One table row: the date column, then two figures (the first is the point of the row). [spoken] is what a screen
 * reader says for the whole row, so each row is ONE node: "1 декабря, вторник: вес 80,2, тренд 80,8 килограмма".
 */
internal class TableLine(
    val date: String,
    val first: String,
    val second: String,
    val spoken: String,
)

@Composable
private fun TableShell(
    tag: String,
    description: String,
    headers: Triple<String, String, String>,
    lines: List<TableLine>,
    total: String,
    state: TableState,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
) {
    val expanded = state.expanded
    val shown = if (expanded) lines else lines.take(ProgressUiState.TABLE_PREVIEW_ROWS)
    Column(modifier = Modifier.fillMaxWidth().semantics { contentDescription = description }.testTag(tag)) {
        // The rows carry their own column names when spoken, so the header is for the eye only.
        TableRow(
            headers.first,
            headers.second,
            headers.third,
            modifier = Modifier.clearAndSetSemantics {},
            header = true,
        )
        shown.forEachIndexed { index, line ->
            HorizontalDivider(color = VytaTheme.colors.emptyLine)
            TableRow(
                line.date,
                line.first,
                line.second,
                modifier =
                    Modifier
                        .semantics(mergeDescendants = true) { contentDescription = line.spoken }
                        .testTag(ProgressTags.tableRow(tag, index)),
            )
        }
        Text(
            text = total,
            style = MaterialTheme.typography.labelSmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(top = VytaSpacing.S, bottom = 2.dp),
        )
        if (lines.size > ProgressUiState.TABLE_PREVIEW_ROWS) {
            VytaTextButton(
                text =
                    if (expanded) {
                        stringResource(R.string.progress_table_collapse)
                    } else {
                        stringResource(R.string.progress_table_show_all, lines.size)
                    },
                onClick = if (expanded) onCollapse else onExpand,
                inline = true,
                modifier = Modifier.testTag(if (expanded) ProgressTags.tableLess(tag) else ProgressTags.tableMore(tag)),
            )
        }
    }
}

@Composable
private fun TableRow(
    date: String,
    first: String,
    second: String,
    modifier: Modifier = Modifier,
    header: Boolean = false,
) {
    val colors = VytaTheme.colors
    val small = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal)
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = if (header) VytaSpacing.Xs else VytaSpacing.S),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = date,
            style = if (header) small else MaterialTheme.typography.bodyMedium,
            color = if (header) colors.sec else colors.ink,
            modifier = Modifier.weight(DATE_WEIGHT),
        )
        Text(
            text = first,
            style = if (header) small else MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = if (header) colors.sec else colors.ink,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(VALUE_WEIGHT),
        )
        Text(
            text = second,
            style = if (header) small else MaterialTheme.typography.bodyMedium,
            color = colors.sec,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(VALUE_WEIGHT),
        )
    }
}

/** The weigh-ins of the period, newest first, as text: the full alternative to the chart. */
@Composable
internal fun WeightTable(
    series: WeightChartUi.Series,
    state: ProgressUiState,
    onEvent: (ProgressEvent) -> Unit,
) {
    val resources = LocalResources.current
    val weekday = LocalDensity.current.fontScale < NO_WEEKDAY_FONT_SCALE
    val lines =
        series.tableRows.map {
            TableLine(
                resources.rowDate(it.date, weekday),
                formatWeight(it.weightKg),
                formatWeight(it.trendKg),
                resources.getString(
                    R.string.progress_table_weight_row_spoken,
                    resources.spokenDate(it.date),
                    resources.spokenKg(it.weightKg),
                    resources.spokenKg(it.trendKg),
                ),
            )
        }
    TableShell(
        tag = ProgressTags.WEIGHT_TABLE,
        description = stringResource(R.string.progress_table_weight_description),
        headers =
            Triple(
                stringResource(R.string.progress_table_col_date),
                stringResource(R.string.progress_table_col_weight),
                stringResource(R.string.progress_table_col_trend),
            ),
        lines = lines,
        total = stringResource(R.string.progress_table_weights_total, lines.size),
        state = state.weightTable,
        onExpand = { onEvent(ProgressEvent.ExpandTable(ProgressTable.WEIGHT)) },
        onCollapse = { onEvent(ProgressEvent.CollapseTable(ProgressTable.WEIGHT)) },
    )
}

/** The days (or weeks) of the intake chart as text; a day in progress says so instead of showing a half total. */
@Composable
internal fun IntakeTable(
    chart: IntakeChartUi,
    state: ProgressUiState,
    onEvent: (ProgressEvent) -> Unit,
) {
    val resources = LocalResources.current
    val weekday = LocalDensity.current.fontScale < NO_WEEKDAY_FONT_SCALE
    val noData = stringResource(R.string.progress_table_no_data)
    val inProgress = stringResource(R.string.progress_table_in_progress)
    val (lines, total) =
        when (chart) {
            is IntakeChartUi.Daily -> {
                chart.tableRows
                    .map { day ->
                        val kcal = (day.eatenKcal ?: 0.0).roundToInt()
                        val norm = day.targetKcal
                        TableLine(
                            resources.rowDate(day.date, weekday),
                            if (day.isToday) inProgress else NumberFormat.integer(kcal),
                            norm?.let { NumberFormat.integer(it) } ?: noData,
                            resources.intakeRowSpoken(resources.spokenDate(day.date), kcal, norm, day.isToday),
                        )
                    }.let { it to stringResource(R.string.progress_table_days_total, it.size) }
            }

            is IntakeChartUi.Weekly -> {
                chart.tableRows
                    .map { week ->
                        val end = week.weekStart.plus(DatePeriod(days = WEEK_LAST_DAY))
                        val kcal = (week.avgKcal ?: 0.0).roundToInt()
                        val range =
                            resources.getString(
                                R.string.progress_date_range,
                                resources.shortDate(week.weekStart),
                                resources.shortDate(end),
                            )
                        TableLine(
                            range,
                            if (week.isCurrent) inProgress else NumberFormat.integer(kcal),
                            week.targetKcal?.let { NumberFormat.integer(it) } ?: noData,
                            resources.intakeRowSpoken(range, kcal, week.targetKcal, week.isCurrent),
                        )
                    }.let { it to stringResource(R.string.progress_table_weeks_total, it.size) }
            }

            IntakeChartUi.Empty -> {
                emptyList<TableLine>() to ""
            }
        }
    TableShell(
        tag = ProgressTags.INTAKE_TABLE,
        description = stringResource(R.string.progress_table_intake_description),
        headers =
            Triple(
                stringResource(R.string.progress_table_col_date),
                stringResource(R.string.progress_table_col_kcal),
                stringResource(R.string.progress_table_col_norm),
            ),
        lines = lines,
        total = total,
        state = state.intakeTable,
        onExpand = { onEvent(ProgressEvent.ExpandTable(ProgressTable.INTAKE)) },
        onCollapse = { onEvent(ProgressEvent.CollapseTable(ProgressTable.INTAKE)) },
    )
}

package app.vyta.ui.progress

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressTable
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.chart
import kotlinx.datetime.daysUntil
import kotlin.math.roundToInt

private val LegendBar = 10.dp
private val LegendBarHeight = 14.dp
private val LegendBarCorner = 2.dp
private const val LEGEND_MAX_SCALE = 1.5f
private val LegendOutline = 1.5.dp
private val LegendNorm = 16.dp

/** Intake against the norm: the mean per day, how the norm stood, the bars (or the table) and what they mean. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IntakeBlock(state: ProgressUiState, onEvent: (ProgressEvent) -> Unit) {
    val resources = LocalResources.current
    val chart = state.intake
    val weekly = chart is IntakeChartUi.Weekly
    val figures = chart.figures(periodDays(state))
    ProgressCard(modifier = Modifier.testTag(ProgressTags.INTAKE_CARD)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.progress_intake_label),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
            if (chart != IntakeChartUi.Empty) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                    itemVerticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = figures.avgKcal?.let { NumberFormat.integer(it.roundToInt()) } ?: "—",
                        style =
                            MaterialTheme.typography.displaySmall.copy(
                                fontSize =
                                    MaterialTheme.typography.displayMedium.fontSize * 0.8f,
                            ),
                        color = VytaTheme.colors.ink,
                    )
                    Text(
                        text = stringResource(R.string.progress_intake_per_day),
                        style = MaterialTheme.typography.bodyLarge,
                        color = VytaTheme.colors.sec,
                    )
                }
                normLine(figures)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = VytaTheme.colors.ink,
                    )
                }
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.progress_intake_complete_days,
                            figures.daysWithFood,
                            figures.daysWithFood,
                            figures.totalDays,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                )
            }
        }
        when (chart) {
            IntakeChartUi.Empty -> {
                Note(
                    stringResource(R.string.progress_intake_empty),
                    modifier = Modifier.testTag(ProgressTags.INTAKE_EMPTY),
                )
            }

            else -> {
                IntakeBody(state, chart, weekly, figures, onEvent, resources)
                TableToggle(
                    showTable = state.intakeTable.shown,
                    tag = ProgressTags.tableToggle(ProgressTable.INTAKE),
                    onToggle = { onEvent(ProgressEvent.ToggleTable(ProgressTable.INTAKE)) },
                )
            }
        }
    }
}

@Composable
private fun normLine(figures: IntakeFigures): String? {
    val avg = figures.avgNormKcal ?: return null
    return if (figures.normChanged) {
        stringResource(
            R.string.progress_intake_norm_now,
            NumberFormat.integer(avg),
            NumberFormat.integer(figures.currentNormKcal ?: avg),
        )
    } else {
        stringResource(R.string.progress_intake_norm_avg, NumberFormat.integer(avg))
    }
}

/** The days the figure covers: the period, or for "Всё" from the first week shown to today. */
private fun periodDays(state: ProgressUiState): Int {
    val fixed = state.contentRange.days
    val first = (state.intake as? IntakeChartUi.Weekly)?.weeks?.firstOrNull()?.weekStart
    return when {
        fixed != null -> fixed
        first != null -> first.daysUntil(state.today) + 1
        else -> 0
    }
}

@Composable
private fun IntakeBody(
    state: ProgressUiState,
    chart: IntakeChartUi,
    weekly: Boolean,
    figures: IntakeFigures,
    onEvent: (ProgressEvent) -> Unit,
    resources: Resources,
) {
    PeriodFade(target = Triple(chart, state.contentRange, state.intakeTable.shown)) { (shown, _, table) ->
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp)) {
            if (table) {
                IntakeTable(shown, state, onEvent)
            } else {
                when (shown) {
                    is IntakeChartUi.Daily -> {
                        IntakeChart(
                            shown.bars(),
                            shown.axis,
                            resources.intakeChartSummary(figures, weekly = false),
                            Modifier.fillMaxWidth(),
                        )
                    }

                    is IntakeChartUi.Weekly -> {
                        IntakeChart(
                            shown.bars(),
                            shown.axis,
                            resources.intakeChartSummary(figures, weekly = true),
                            Modifier.fillMaxWidth(),
                        )
                    }

                    IntakeChartUi.Empty -> {
                        Unit
                    }
                }
                IntakeLegend(shown, weekly)
                Text(
                    text =
                        stringResource(
                            if (weekly) R.string.progress_intake_foot_weekly else R.string.progress_intake_foot_daily,
                        ),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = VytaTheme.colors.sec,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntakeLegend(chart: IntakeChartUi, weekly: Boolean) {
    val colors = VytaTheme.colors.chart
    val hasOver = chart.hasOverNormDay()
    val hasCurrent = chart.hasCurrentBar()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M + 2.dp),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        LegendItem(
            stringResource(if (weekly) R.string.progress_intake_legend_week else R.string.progress_intake_legend_day),
        ) { BarMark(fill = colors.bar) }
        LegendItem(stringResource(R.string.progress_intake_legend_norm)) {
            Box(Modifier.size(LegendNorm, 2.dp).background(colors.norm))
        }
        if (hasOver) {
            LegendItem(stringResource(R.string.progress_intake_legend_over)) { BarMark(outline = colors.barOutline) }
        }
        if (hasCurrent) {
            LegendItem(
                stringResource(
                    if (weekly) R.string.progress_intake_legend_week_now else R.string.progress_intake_legend_today,
                ),
            ) { BarMark(fill = colors.todayFill, outline = colors.barOutline) }
        }
    }
}

/** A legend bar: 10 x 14 dp, square corners of 2 dp (a bar, not a pill), growing with the font up to 1.5 times. */
@Composable
private fun BarMark(fill: Color? = null, outline: Color? = null) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, LEGEND_MAX_SCALE)
    val shape = RoundedCornerShape(LegendBarCorner)
    Box(
        Modifier
            .size(LegendBar * scale, LegendBarHeight * scale)
            .then(if (fill != null) Modifier.clip(shape).background(fill) else Modifier)
            .then(if (outline != null) Modifier.border(LegendOutline, outline, shape) else Modifier),
    )
}

@Composable
internal fun TableToggle(
    showTable: Boolean,
    tag: String,
    onToggle: () -> Unit,
) {
    VytaTextButton(
        text = stringResource(if (showTable) R.string.progress_table_hide else R.string.progress_table_show),
        onClick = onToggle,
        inline = true,
        modifier = Modifier.testTag(tag),
    )
}

private fun IntakeChartUi.hasOverNormDay(): Boolean =
    when (this) {
        is IntakeChartUi.Daily -> days.any { overNorm(it.eatenKcal, it.targetKcal) && !it.isToday }
        is IntakeChartUi.Weekly -> weeks.any { overNorm(it.avgKcal, it.targetKcal) && !it.isCurrent }
        IntakeChartUi.Empty -> false
    }

private fun overNorm(kcal: Double?, target: Int?): Boolean = kcal != null && target != null && kcal > target

private fun IntakeChartUi.hasCurrentBar(): Boolean =
    when (this) {
        is IntakeChartUi.Daily -> days.any { it.isToday && it.eatenKcal != null }
        is IntakeChartUi.Weekly -> weeks.any { it.isCurrent && it.avgKcal != null }
        IntakeChartUi.Empty -> false
    }

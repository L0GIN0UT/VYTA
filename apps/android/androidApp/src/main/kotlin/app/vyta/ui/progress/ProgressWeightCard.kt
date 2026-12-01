@file:Suppress("TooManyFunctions") // the parts of one card

package app.vyta.ui.progress

import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressTable
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.shared.presentation.progress.TargetPlacement
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.shared.weight.WeightPoint
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.chart

private val CardPadding = VytaSpacing.L
private val LegendDot = 8.dp
private val LegendLine = 16.dp
private val NoteIcon = 20.dp
private val EmptyBorder = 1.5.dp

/** The card of one chart block: surface, large corners, one gap between its parts. */
@Composable
internal fun ProgressCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(VytaTheme.colors.surf)
                .padding(CardPadding),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp),
        content = { content() },
    )
}

/** Weight and trend: the hero figure, how it moved, the chart (or its table) and the way to add a weigh-in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeightBlock(state: ProgressUiState, onEvent: (ProgressEvent) -> Unit) {
    val resources = LocalResources.current
    val chart = state.weight
    ProgressCard(modifier = Modifier.testTag(ProgressTags.WEIGHT_CARD)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            itemVerticalAlignment = Alignment.Top,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(chart.labelRes()),
                    style =
                        MaterialTheme.typography.bodyMedium.copy(
                            fontSize = MaterialTheme.typography.bodySmall.fontSize,
                        ),
                    color = VytaTheme.colors.sec,
                )
                chart.heroKg()?.let { Hero(formatWeight(it)) }
            }
            if (chart !is WeightChartUi.Empty) {
                VytaPrimaryButton(
                    text = stringResource(R.string.progress_weigh_in_button),
                    onClick = { onEvent(ProgressEvent.OpenWeighIn(null)) },
                    size = VytaButtonSize.Medium,
                    leadingIcon = R.drawable.ic_ph_plus,
                    modifier = Modifier.testTag(ProgressTags.WEIGH_IN_BUTTON),
                )
            }
        }
        WeightLines(chart, state, resources)
        when (chart) {
            is WeightChartUi.Empty -> EmptyWeight(chart, onEvent)
            is WeightChartUi.OutOfRange -> Note(stringResource(R.string.progress_out_of_range))
            else -> WeightBody(state, chart, onEvent)
        }
        // A table only exists for a series of weigh-ins; an empty or single card has nothing to switch to.
        if (chart is WeightChartUi.Series) {
            TableToggle(
                showTable = state.weightTable.shown,
                tag = ProgressTags.tableToggle(ProgressTable.WEIGHT),
                onToggle = { onEvent(ProgressEvent.ToggleTable(ProgressTable.WEIGHT)) },
            )
        }
    }
}

@Composable
private fun Hero(value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        Text(
            text = value,
            style = MaterialTheme.typography.displayMedium,
            color = VytaTheme.colors.ink,
            modifier = Modifier.testTag(ProgressTags.WEIGHT_HERO),
        )
        Text(
            text = stringResource(R.string.progress_weight_unit),
            style = MaterialTheme.typography.bodyLarge,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(bottom = VytaSpacing.S),
        )
    }
}

private fun WeightChartUi.labelRes(): Int =
    when (this) {
        is WeightChartUi.Empty -> R.string.progress_weight_label_plain
        is WeightChartUi.OutOfRange, is WeightChartUi.Single -> R.string.progress_weight_label_last
        is WeightChartUi.Series -> R.string.progress_weight_label_trend
    }

private fun WeightChartUi.heroKg(): Double? =
    when (this) {
        is WeightChartUi.Empty -> null
        is WeightChartUi.OutOfRange -> latest.weightKg
        is WeightChartUi.Single -> point.weightKg
        is WeightChartUi.Series -> latest.trendKg
    }

/** How it moved, and when the last weigh-in was: two quiet lines under the figure. */
@Composable
private fun WeightLines(
    chart: WeightChartUi,
    state: ProgressUiState,
    resources: Resources,
) {
    val change =
        (chart as? WeightChartUi.Series)?.let {
            resources.changeText(it.change, state.contentRange, it.gaps.isNotEmpty())
        }
    val last = chart.lastPoint()
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        change?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                color = VytaTheme.colors.ink,
                modifier = Modifier.testTag(ProgressTags.WEIGHT_CHANGE),
            )
        }
        last?.let {
            val ago = resources.agoText(it.date, state.today)
            Text(
                text =
                    if (chart is WeightChartUi.Series) {
                        resources.getString(R.string.progress_last_ago, formatWeight(it.weightKg), ago)
                    } else {
                        resources.getString(R.string.progress_last_date_only, ago, resources.shortDate(it.date))
                    },
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

private fun WeightChartUi.lastPoint(): WeightPoint? =
    when (this) {
        is WeightChartUi.Empty -> null
        is WeightChartUi.OutOfRange -> latest
        is WeightChartUi.Single -> point
        is WeightChartUi.Series -> latest
    }

@Composable
private fun WeightBody(
    state: ProgressUiState,
    chart: WeightChartUi,
    onEvent: (ProgressEvent) -> Unit,
) {
    val resources = LocalResources.current
    PeriodFade(target = Triple(chart, state.contentRange, state.weightTable.shown)) { (shown, range, table) ->
        val hasGap = (shown as? WeightChartUi.Series)?.gaps?.isNotEmpty() == true
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp)) {
            if (table) {
                (shown as? WeightChartUi.Series)?.let { WeightTable(it, state, onEvent) }
            } else {
                WeightChart(
                    chart = shown,
                    range = range,
                    today = state.today,
                    description = resources.weightChartSummary(shown, range),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (shown is WeightChartUi.Single) Note(stringResource(R.string.progress_note_single))
                if (hasGap) Note(stringResource(R.string.progress_note_gap))
                WeightLegend(shown)
            }
        }
    }
}

@Composable
private fun EmptyWeight(empty: WeightChartUi.Empty, onEvent: (ProgressEvent) -> Unit) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .border(BorderStroke(EmptyBorder, colors.hatch), VytaShapes.Card)
                .padding(VytaSpacing.M + 2.dp)
                .testTag(ProgressTags.WEIGHT_EMPTY),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            text = stringResource(R.string.progress_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.sec,
        )
        VytaPrimaryButton(
            text = stringResource(R.string.progress_weigh_in_button),
            onClick = { onEvent(ProgressEvent.OpenWeighIn(null)) },
            modifier = Modifier.fillMaxWidth().testTag(ProgressTags.WEIGHT_EMPTY_BUTTON),
        )
        empty.profileWeightKg?.let {
            Text(
                text = stringResource(R.string.progress_empty_profile_hint, formatWeight(it)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
    }
}

/** A calm information strip: a fact about the picture, never a warning. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(VytaTheme.colors.surf2)
                .padding(horizontal = VytaSpacing.M, vertical = VytaSpacing.S + 2.dp)
                .testTag(ProgressTags.WEIGHT_NOTE),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_info),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(NoteIcon),
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeightLegend(chart: WeightChartUi) {
    val colors = VytaTheme.colors.chart
    val hasTarget =
        when (chart) {
            is WeightChartUi.Series -> chart.target?.placement is TargetPlacement.Line
            is WeightChartUi.Single -> chart.target?.placement is TargetPlacement.Line
            else -> false
        }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M + 2.dp),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        LegendItem(stringResource(R.string.progress_legend_weigh_in)) {
            LegendMark(LegendDot, LegendDot, colors.weighIn)
        }
        LegendItem(stringResource(R.string.progress_legend_trend)) {
            LegendMark(LegendLine, 3.dp, colors.trend)
        }
        if (hasTarget) {
            LegendItem(stringResource(R.string.progress_legend_target)) {
                Canvas(Modifier.size(LegendLine, 4.dp)) {
                    drawLine(
                        colors.target,
                        Offset(0f, size.height / 2f),
                        Offset(size.width, size.height / 2f),
                        strokeWidth = 1.5f.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LegendItem(label: String, mark: @Composable () -> Unit) {
    val lineHeight =
        with(LocalDensity.current) {
            MaterialTheme.typography.labelSmall.lineHeight
                .toDp()
        }
    // The mark sits centred on the FIRST line of the label, however many lines the label takes at a large font.
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        Box(modifier = Modifier.height(lineHeight), contentAlignment = Alignment.Center) { mark() }
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = VytaTheme.colors.sec)
    }
}

@Composable
private fun LegendMark(
    width: Dp,
    height: Dp,
    color: Color,
) {
    Box(Modifier.size(width, height).clip(VytaShapes.Chip).background(color))
}

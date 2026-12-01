@file:Suppress("TooManyFunctions") // the chart and the small drawing helpers it is made of

package app.vyta.ui.progress

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.TargetPlacement
import app.vyta.shared.presentation.progress.Ticks
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.shared.presentation.progress.WeightGap
import app.vyta.shared.presentation.progress.WeightTargetUi
import app.vyta.shared.weight.WeightPoint
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.chart
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

private const val DENSE_DAYS = 60
private const val NEAR_POINTS = 4
private val DotRadius = 3.dp
private val DenseDotRadius = 2.dp
private val TrendStroke = 2.5.dp
private val GapChipPadding = 8.dp
private val GapChipCorner = 10.dp
private val HaloRadius = 7.dp
private val MarkerRadius = 4.5.dp
private val TargetStroke = 1.5.dp
private val LabelInset = 4.dp
private val LabelNudge = 2.dp
private val DashOn = 5.dp
private val DashOff = 4.dp
private val GapChipPadY = 1.dp
private val HairlineStroke = 1.dp

/** The days a chart spans: the chosen period, or from the first weigh-in for "Всё"; always at least two. */
internal fun weightWindowStart(
    range: ProgressRange,
    today: LocalDate,
    first: LocalDate,
): LocalDate {
    val from = range.days?.let { today.minus(DatePeriod(days = it - 1)) } ?: first
    return if (from.daysUntil(today) < 1) today.minus(DatePeriod(days = 1)) else from
}

/**
 * The weight chart on a Compose canvas. Weigh-ins are quiet dots, the trend is the accent line, drawn per run so
 * nothing is drawn across a gap (a chip says how long it was). One semantics node carries the numbers ([description]);
 * the table under "Показать таблицей" is the full alternative.
 */
@Composable
internal fun WeightChart(
    chart: WeightChartUi,
    range: ProgressRange,
    today: LocalDate,
    description: String,
    modifier: Modifier = Modifier,
) {
    val data = chart.toPlotData() ?: return
    val resources = LocalResources.current
    val colors = VytaTheme.colors.chart
    val surf = VytaTheme.colors.surf
    val ink = VytaTheme.colors.ink
    val line = VytaTheme.colors.line
    val fontScale = LocalDensity.current.fontScale
    val measurer = rememberTextMeasurer()
    val baseStyle = MaterialTheme.typography.labelSmall
    val labelStyle = remember(baseStyle, colors.label) { baseStyle.copy(color = colors.label) }
    val yTexts = remember(data.ticks) { data.ticks.values.map { formatWeight(it) } }
    val from = weightWindowStart(range, today, data.points.first().date)
    val total = from.daysUntil(today) + 1
    val targetText = data.target?.let { targetLabel(resources, it) }
    val gapTexts =
        data.gaps.map {
            resources.getQuantityString(R.plurals.progress_gap_chip, it.days, it.days)
        }
    val xLabels =
        xLabelIndexes(total, fontScale).map { index ->
            val date = from.plus(DatePeriod(days = index))
            index to
                if (date == today) resources.getString(R.string.progress_today_short) else resources.shortDate(date)
        }
    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(chartHeight(WeightChartHeight, fontScale))
                .clipToBounds()
                .testTag(ProgressTags.WEIGHT_CHART)
                .clearAndSetSemantics { contentDescription = description },
    ) {
        val yLabels = yTexts.map { measurer.measure(it, labelStyle) }
        val xHeight = measurer.measure("0", labelStyle).size.height
        val gutter = (yLabels.maxOfOrNull { it.size.width } ?: 0) + GutterGap.toPx()
        val plot =
            Plot(
                gutter,
                size.width - PlotInsetRight.toPx(),
                PlotInsetTop.toPx(),
                size.height - xHeight - XLabelGap.toPx() * 2,
            )
        val slot = plot.width / total

        fun xOf(date: LocalDate) = plot.left + (from.daysUntil(date) + SLOT_CENTRE) * slot
        val span = (data.ticks.max - data.ticks.min).takeIf { it > 0.0 } ?: 1.0

        fun yOf(kg: Double) = plot.bottom - ((kg - data.ticks.min) / span).toFloat() * plot.height

        data.ticks.values.forEachIndexed { i, tick ->
            val y = yOf(tick)
            hairline(plot, y, colors.grid)
            drawLabelAt(yLabels[i], plot.left - GutterGap.toPx(), y - yLabels[i].size.height / 2f, LabelAnchor.END)
        }
        data.target?.let {
            drawTarget(it, ::yOf, plot, colors.target, surf, measurer, labelStyle, targetText.orEmpty(), data.points)
        }

        data.points.forEach { p ->
            val radius = if (total > DENSE_DAYS) DenseDotRadius else DotRadius
            drawCircle(colors.weighIn, radius.toPx(), Offset(xOf(p.date), yOf(p.weightKg)))
        }
        data.runs.forEach { run -> if (run.size > 1) drawTrend(run, ::xOf, ::yOf, colors.trend) }
        if (data.hasTrendLine()) {
            val last = data.points.last()
            val center = Offset(xOf(last.date), yOf(last.trendKg))
            drawCircle(surf, HaloRadius.toPx(), center)
            drawCircle(ink, MarkerRadius.toPx(), center)
        }
        data.gaps.forEachIndexed { i, gap ->
            val layout = measurer.measure(gapTexts[i], labelStyle)
            val cx = (xOf(gap.from) + xOf(gap.to)) / 2f
            drawGapChip(layout, cx, (plot.top + plot.bottom) / 2f, surf, line)
        }
        drawXLabels(xLabels, measurer, labelStyle, plot, slot)
    }
}

/** What the canvas draws, whether the chart is one weigh-in or a series. */
private class PlotData(
    val points: List<WeightPoint>,
    val runs: List<List<WeightPoint>>,
    val gaps: List<WeightGap>,
    val ticks: Ticks,
    val target: WeightTargetUi?,
)

private fun PlotData.hasTrendLine(): Boolean = runs.any { it.size > 1 } || runs.size > 1

private fun WeightChartUi.toPlotData(): PlotData? =
    when (this) {
        is WeightChartUi.Series -> PlotData(points, runs, gaps, ticks, target)
        is WeightChartUi.Single -> PlotData(listOf(point), listOf(listOf(point)), emptyList(), ticks, target)
        is WeightChartUi.Empty, is WeightChartUi.OutOfRange -> null
    }

private fun targetLabel(resources: Resources, target: WeightTargetUi): String {
    val kg = formatWeight(target.kg)
    return when (val placement = target.placement) {
        is TargetPlacement.Line -> {
            resources.getString(R.string.progress_target_label, kg)
        }

        is TargetPlacement.Edge -> {
            resources.getString(
                if (placement.above) R.string.progress_target_label_above else R.string.progress_target_label_below,
                kg,
            )
        }
    }
}

private fun DrawScope.drawTrend(
    run: List<WeightPoint>,
    xOf: (LocalDate) -> Float,
    yOf: (Double) -> Float,
    color: Color,
) {
    val path = Path()
    run.forEachIndexed { i, p ->
        val x = xOf(p.date)
        val y = yOf(p.trendKg)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(
        path,
        color,
        style = Stroke(width = TrendStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/**
 * The goal weight: a dashed line when it is near the data (the axis already reaches it), otherwise a quiet marker with
 * an arrow at the edge of the plot so one far-away goal cannot flatten the chart.
 */
@Suppress("LongParameterList")
private fun DrawScope.drawTarget(
    target: WeightTargetUi,
    yOf: (Double) -> Float,
    plot: Plot,
    color: Color,
    halo: Color,
    measurer: TextMeasurer,
    style: TextStyle,
    text: String,
    points: List<WeightPoint>,
) {
    val layout = measurer.measure(text, style)
    val inset = LabelInset.toPx()
    when (val placement = target.placement) {
        is TargetPlacement.Line -> {
            val y = yOf(target.kg)
            drawLine(
                color,
                Offset(plot.left, y),
                Offset(plot.right, y),
                strokeWidth = TargetStroke.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx())),
            )
            // The label goes to the end of the line where the weigh-ins are farther from it.
            val atStart =
                distance(points.take(NEAR_POINTS), target.kg) > distance(points.takeLast(NEAR_POINTS), target.kg)
            val x = if (atStart) plot.left + LabelNudge.toPx() else plot.right - layout.size.width - inset
            drawLabelBackground(layout, x, y - layout.size.height - LabelNudge.toPx(), halo)
            drawLabelAt(layout, x, y - layout.size.height - LabelNudge.toPx(), LabelAnchor.START)
        }

        is TargetPlacement.Edge -> {
            val y =
                if (placement.above) {
                    plot.top + LabelNudge.toPx()
                } else {
                    plot.bottom - layout.size.height -
                        LabelNudge.toPx()
                }
            drawLabelBackground(layout, plot.left + inset, y, halo)
            drawLabelAt(layout, plot.left + inset, y, LabelAnchor.START)
        }
    }
}

private fun distance(points: List<WeightPoint>, targetKg: Double): Double =
    if (points.isEmpty()) 0.0 else points.sumOf { abs(it.weightKg - targetKg) } / points.size

private fun DrawScope.drawLabelBackground(
    layout: TextLayoutResult,
    x: Float,
    y: Float,
    color: Color,
) {
    val pad = LabelInset.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(x - pad, y),
        size = Size(layout.size.width + 2 * pad, layout.size.height.toFloat()),
        cornerRadius = CornerRadius(pad),
    )
}

private fun DrawScope.drawGapChip(
    layout: TextLayoutResult,
    centerX: Float,
    centerY: Float,
    fill: Color,
    border: Color,
) {
    val padX = GapChipPadding.toPx()
    val padY = GapChipPadY.toPx()
    val width = layout.size.width + 2 * padX
    val height = layout.size.height + 2 * padY
    // Kept inside the canvas at both ends: a break at the very edge must not push its chip out of the picture.
    val left = (centerX - width / 2f).coerceIn(0f, (size.width - width).coerceAtLeast(0f))
    val topLeft = Offset(left, centerY - height / 2f)
    val radius = CornerRadius(GapChipCorner.toPx())
    drawRoundRect(fill, topLeft, Size(width, height), radius)
    drawRoundRect(border, topLeft, Size(width, height), radius, style = Stroke(HairlineStroke.toPx()))
    drawText(layout, topLeft = Offset(topLeft.x + padX, topLeft.y + padY))
}

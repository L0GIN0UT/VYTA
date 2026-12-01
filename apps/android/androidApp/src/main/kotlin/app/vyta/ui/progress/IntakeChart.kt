@file:Suppress("MatchingDeclarationName") // the composable or the extension is the point of the file

package app.vyta.ui.progress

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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.IntakeAxis
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.ui.theme.VytaChartColors
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.chart
import kotlinx.datetime.LocalDate
import kotlin.math.max
import kotlin.math.min

/** One bar of either chart: a day (daily chart) or a week (weekly chart); [current] is not finished yet. */
internal class IntakeBar(
    val kcal: Double?,
    val target: Int?,
    val current: Boolean,
    val date: LocalDate,
    /** A week (the weekly chart), not a day: the last bar is then "эта неделя", not "сегодня". */
    val weekly: Boolean = false,
)

internal fun IntakeChartUi.Daily.bars(): List<IntakeBar> =
    days.map { IntakeBar(it.eatenKcal, it.targetKcal, it.isToday, it.date) }

internal fun IntakeChartUi.Weekly.bars(): List<IntakeBar> =
    weeks.map { IntakeBar(it.avgKcal, it.targetKcal, it.isCurrent, it.weekStart, weekly = true) }

private val MaxBarWidth = 20.dp
private val MinBarWidth = 1.8.dp
private val NarrowBar = 4.dp
private val BarCorner = 3.dp
private val NarrowCorner = 1.dp
private val OutlineStroke = 1.5.dp
private val NormStroke = 1.5.dp
private val HaloStroke = 4.dp
private val CutHeight = 3.dp
private const val WIDE_SLOT_DP = 6f
private const val WIDE_FILL = 0.74f
private const val NARROW_FILL = 0.7f
private const val KCAL_LABEL_STEP = 1000
private const val CUT_DEPTH_STEPS = 3

/**
 * The calorie bars on a canvas. A day or week without food is a gap, never a zero bar. The part of a bar above the
 * norm is outlined instead of red, today (or the current week) is outlined with a soft fill because it is not
 * finished, the norm is a stepped line with a surface halo, and an implausible day is cut at the top and labelled
 * with its real value. One semantics node carries the numbers ([description]); the table is the full alternative.
 */
@Composable
internal fun IntakeChart(
    bars: List<IntakeBar>,
    axis: IntakeAxis,
    description: String,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val colors = VytaTheme.colors.chart
    val fontScale = LocalDensity.current.fontScale
    val measurer = rememberTextMeasurer()
    val baseStyle = MaterialTheme.typography.labelSmall
    val labelStyle = remember(baseStyle, colors.label) { baseStyle.copy(color = colors.label) }
    val lastLabel =
        resources.getString(
            if (bars.lastOrNull()?.weekly ==
                true
            ) {
                R.string.progress_this_week
            } else {
                R.string.progress_today_short
            },
        )
    val xLabels =
        xLabelIndexes(bars.size, fontScale).map { index ->
            val label = if (index == bars.lastIndex) lastLabel else resources.shortDate(bars[index].date)
            index to label
        }
    val clipped = axis.clipped.filter { it.labelled }
    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(chartHeight(IntakeChartHeight, fontScale))
                .clipToBounds()
                .testTag(ProgressTags.INTAKE_CHART)
                .clearAndSetSemantics { contentDescription = description },
    ) {
        val gridTicks = axis.ticks.filter { it % KCAL_LABEL_STEP == 0 }.let { if (it.size < 2) axis.ticks else it }
        val yLabels = gridTicks.map { measurer.measure(NumberFormat.integer(it), labelStyle) }
        val xHeight = measurer.measure("0", labelStyle).size.height
        val gutter = (yLabels.maxOfOrNull { it.size.width } ?: 0) + GutterGap.toPx()
        val top = if (clipped.isEmpty()) PlotInsetTop.toPx() else ClippedLabelInsetTop.toPx()
        val plot = Plot(gutter, size.width - PlotInsetRight.toPx(), top, size.height - xHeight - XLabelGap.toPx() * 2)
        val yMax = axis.yMaxKcal.toFloat()

        fun yOf(kcal: Double) = plot.bottom - min(kcal.toFloat(), yMax) / yMax * plot.height

        gridTicks.forEachIndexed { i, tick ->
            val y = yOf(tick.toDouble())
            hairline(plot, y, colors.grid)
            drawLabelAt(yLabels[i], plot.left - GutterGap.toPx(), y - yLabels[i].size.height / 2f, LabelAnchor.END)
        }
        val slot = plot.width / max(bars.size, 1)
        val barWidth =
            (
                slot *
                    if (slot >
                        WIDE_SLOT_DP.dp.toPx()
                    ) {
                        WIDE_FILL
                    } else {
                        NARROW_FILL
                    }
            ).coerceIn(MinBarWidth.toPx(), MaxBarWidth.toPx())
        val clippedIndexes = axis.clipped.map { it.index }.toSet()
        bars.forEachIndexed { i, bar ->
            val kcal = bar.kcal ?: return@forEachIndexed
            val x = plot.left + i * slot + (slot - barWidth) / 2f
            drawBar(bar, kcal, x, barWidth, plot.bottom, ::yOf, colors)
            if (i in clippedIndexes) drawCut(x, barWidth, yOf(axis.yMaxKcal.toDouble()), plot.bottom, colors)
        }
        drawNormLine(bars, plot, slot, ::yOf, colors)
        clipped.forEach { c ->
            val x = plot.left + c.index * slot + slot / 2f
            val layout =
                measurer.measure(
                    resources.getString(R.string.progress_clipped_label, NumberFormat.integer(c.valueKcal)),
                    labelStyle,
                )
            drawLabelAt(layout, x, 0f, LabelAnchor.CENTER)
        }
        drawXLabels(xLabels, measurer, labelStyle, plot, slot)
    }
}

/** A bar with rounded top corners; [narrow] bars (dense weekly or long ranges) skip the over-norm outline. */
@Suppress("LongParameterList") // the geometry of one bar, passed flat to stay allocation-free in draw
private fun DrawScope.drawBar(
    bar: IntakeBar,
    kcal: Double,
    x: Float,
    width: Float,
    bottom: Float,
    yOf: (Double) -> Float,
    colors: VytaChartColors,
) {
    val narrow = width < NarrowBar.toPx()
    val top = yOf(kcal)
    val outline = OutlineStroke.toPx()
    when {
        bar.current -> {
            val inset = outline / 2f
            val path = barPath(x + inset, top + inset, width - outline, bottom - inset, BarCorner.toPx())
            drawPath(path, colors.todayFill)
            drawPath(path, colors.barOutline, style = Stroke(outline, join = StrokeJoin.Round))
        }

        bar.target != null && kcal > bar.target && !narrow -> {
            // The part up to the norm is solid, the part above it only outlined: over the norm is a fact, not an alarm.
            val norm = yOf(bar.target.toDouble())
            drawRect(
                colors.bar,
                Offset(x, norm + 1f),
                androidx.compose.ui.geometry
                    .Size(width, bottom - norm - 1f),
            )
            val inset = outline / 2f
            val path = barPath(x + inset, top + inset, width - outline, norm - inset, BarCorner.toPx())
            drawPath(path, colors.barOutline, style = Stroke(outline, join = StrokeJoin.Round))
        }

        else -> {
            drawPath(barPath(x, top, width, bottom, if (narrow) NarrowCorner.toPx() else BarCorner.toPx()), colors.bar)
        }
    }
}

private fun barPath(
    x: Float,
    top: Float,
    width: Float,
    bottom: Float,
    corner: Float,
): Path {
    val radius = min(corner, min(width / 2f, max(bottom - top, 0f)))
    return Path().apply {
        addRoundRect(
            RoundRect(
                Rect(x, top, x + width, bottom),
                topLeft = CornerRadius(radius),
                topRight = CornerRadius(radius),
                bottomLeft = CornerRadius.Zero,
                bottomRight = CornerRadius.Zero,
            ),
        )
    }
}

/** A small slanted gap just under the top of a clipped bar: it reads as "continues", not as a short day. */
private fun DrawScope.drawCut(
    x: Float,
    width: Float,
    top: Float,
    bottom: Float,
    colors: VytaChartColors,
) {
    val y = min(top + CUT_DEPTH_STEPS * CutHeight.toPx(), bottom)
    val path =
        Path().apply {
            moveTo(x - 1f, y + CutHeight.toPx() / 2f)
            lineTo(x + width + 1f, y - CutHeight.toPx() / 2f)
            lineTo(x + width + 1f, y - CutHeight.toPx() * 2f)
            lineTo(x - 1f, y - CutHeight.toPx())
            close()
        }
    drawPath(path, colors.halo)
}

/** The norm as a stepped line (a new level starts where its day starts) with a surface halo under it. */
private fun DrawScope.drawNormLine(
    bars: List<IntakeBar>,
    plot: Plot,
    slot: Float,
    yOf: (Double) -> Float,
    colors: VytaChartColors,
) {
    val path = Path()
    var previous: Int? = null
    bars.forEachIndexed { i, bar ->
        val target = bar.target ?: return@forEachIndexed
        val xStart = plot.left + i * slot
        when {
            previous == null -> {
                path.moveTo(plot.left, yOf(target.toDouble()))
            }

            target != previous -> {
                path.lineTo(xStart, yOf((previous ?: target).toDouble()))
                path.lineTo(xStart, yOf(target.toDouble()))
            }
        }
        previous = target
    }
    val last = previous ?: return
    path.lineTo(plot.right, yOf(last.toDouble()))
    drawPath(path, colors.halo, style = Stroke(HaloStroke.toPx(), join = StrokeJoin.Round))
    drawPath(path, colors.norm, style = Stroke(NormStroke.toPx(), join = StrokeJoin.Round))
}

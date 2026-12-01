package app.vyta.ui.progress

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Plot height of the weight chart at 100 % font; it grows a little with the font so the labels keep their room. */
internal val WeightChartHeight = 168.dp
internal val IntakeChartHeight = 150.dp
internal val ChartHeightPerFontStep = 56.dp

/** Space left of the plot for the value labels is measured from the labels; this is the gap to the plot. */
internal val GutterGap = 6.dp
internal val PlotInsetRight = 8.dp
internal val PlotInsetTop = 8.dp
internal val ClippedLabelInsetTop = 20.dp
internal val XLabelGap = 4.dp

/** From this font scale on the x axis shows its two ends only: four labels would touch. */
private const val TWO_LABEL_FONT_SCALE = 1.2f

internal fun chartHeight(base: Dp, fontScale: Float): Dp = base + ChartHeightPerFontStep * (fontScale - 1f)

/** Indexes of the date labels under a chart of [count] slots: the two ends and two inner ones, or the ends only. */
internal fun xLabelIndexes(count: Int, fontScale: Float): List<Int> {
    if (count <= 1) return listOf(0)
    val last = count - 1
    return if (fontScale > TWO_LABEL_FONT_SCALE || count < MIN_SLOTS_FOR_FOUR_LABELS) {
        listOf(0, last)
    } else {
        listOf(0, (last * THIRD).roundToInt(), (last * TWO_THIRDS).roundToInt(), last).distinct()
    }
}

private const val MIN_SLOTS_FOR_FOUR_LABELS = 7

/** A bar or a day sits in the middle of its slot. */
internal const val SLOT_CENTRE = 0.5f
private const val THIRD = 1f / 3f
private const val TWO_THIRDS = 2f / 3f

/** A label centred on [x], or starting at it, or ending at it, kept inside [0, width]. */
internal enum class LabelAnchor { START, CENTER, END }

internal fun DrawScope.drawLabelAt(
    layout: TextLayoutResult,
    x: Float,
    y: Float,
    anchor: LabelAnchor,
) {
    val left =
        when (anchor) {
            LabelAnchor.START -> x
            LabelAnchor.CENTER -> x - layout.size.width / 2f
            LabelAnchor.END -> x - layout.size.width
        }
    drawText(layout, topLeft = Offset(left.coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f)), y))
}

internal fun TextMeasurer.measureLabel(text: String, style: TextStyle): TextLayoutResult = measure(text, style)

/** The plot rectangle of a chart, in pixels. */
internal class Plot(
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val size: Size get() = Size(width, height)
}

internal fun DrawScope.hairline(
    plot: Plot,
    y: Float,
    color: Color,
) {
    drawLine(color, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1.dp.toPx())
}

/** The date labels under a plot: the first starts at the left edge, the last ends at the right one. */
internal fun DrawScope.drawXLabels(
    labels: List<Pair<Int, String>>,
    measurer: TextMeasurer,
    style: TextStyle,
    plot: Plot,
    slot: Float,
) {
    labels.forEachIndexed { i, (index, text) ->
        val layout = measurer.measure(text, style)
        val (anchor, x) =
            when (i) {
                0 -> LabelAnchor.START to plot.left
                labels.lastIndex -> LabelAnchor.END to plot.right
                else -> LabelAnchor.CENTER to plot.left + (index + SLOT_CENTRE) * slot
            }
        drawLabelAt(layout, x, plot.bottom + XLabelGap.toPx(), anchor)
    }
}

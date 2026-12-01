@file:Suppress("MatchingDeclarationName") // the component is FitRow; the mode is its option

package app.vyta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** A leading column narrower than this is unreadable, so [FitRowMode.LeadingFill] stacks by default below it. */
private val DEFAULT_MIN_LEADING_WIDTH = 120.dp

/** How [FitRow] shares the row when everything fits on one line. */
enum class FitRowMode {
    /** Children get equal widths (buttons, macro columns); stacked, each one fills the width. */
    Equal,

    /** The first child takes what the others leave (text + action); stacked, the others sit at the end. */
    LeadingFill,
}

/**
 * "Inline if it fits, otherwise stack" instead of a font-scale threshold: the children are measured and put on one
 * line only if they fit there, else one under another. No text is ever truncated to make a row work.
 *
 * @param minLeadingWidth [FitRowMode.LeadingFill] only: the first child stays inline only while it keeps at least
 * this width (or its whole single-line width, if that is narrower); a narrower column would be unreadable.
 * @param wrapping the children can wrap their own text, so only their narrowest width (the longest unbreakable word)
 * has to fit on the line, not the whole single-line text.
 * @param equalHeight inline children are all as high as the tallest one (so a child can pin something to its bottom).
 */
@Composable
fun FitRow(
    modifier: Modifier = Modifier,
    mode: FitRowMode = FitRowMode.Equal,
    horizontalGap: Dp = 8.dp,
    verticalGap: Dp = 8.dp,
    minLeadingWidth: Dp = DEFAULT_MIN_LEADING_WIDTH,
    wrapping: Boolean = false,
    equalHeight: Boolean = false,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val hGap = horizontalGap.roundToPx()
        val vGap = verticalGap.roundToPx()
        val natural =
            measurables.map {
                if (wrapping) it.minIntrinsicWidth(Constraints.Infinity) else it.maxIntrinsicWidth(Constraints.Infinity)
            }
        val gaps = hGap * max(0, measurables.size - 1)
        val inline =
            when (mode) {
                FitRowMode.Equal -> {
                    natural.sum() + gaps <= constraints.maxWidth
                }

                FitRowMode.LeadingFill -> {
                    val others = natural.drop(1).sum() + gaps
                    // At least its narrowest width (the longest unbreakable chunk), else the readable minimum.
                    val narrowest = measurables.firstOrNull()?.minIntrinsicWidth(Constraints.Infinity) ?: 0
                    val needed = maxOf(narrowest, minOf(natural.firstOrNull() ?: 0, minLeadingWidth.roundToPx()))
                    constraints.maxWidth - others >= needed
                }
            }
        if (inline) {
            layoutInline(measurables, InlineSpec(natural, mode, hGap, verticalAlignment, equalHeight), constraints)
        } else {
            layoutStacked(measurables, natural, mode, constraints, vGap)
        }
    }
}

/** How the children of an inline [FitRow] are sized and placed. */
private data class InlineSpec(
    val natural: List<Int>,
    val mode: FitRowMode,
    val gap: Int,
    val alignment: Alignment.Vertical,
    val equalHeight: Boolean,
)

private fun MeasureScope.layoutInline(
    measurables: List<Measurable>,
    spec: InlineSpec,
    constraints: Constraints,
): MeasureResult {
    val natural = spec.natural
    val mode = spec.mode
    val gap = spec.gap
    val alignment = spec.alignment
    val equalHeight = spec.equalHeight
    val widths =
        when (mode) {
            FitRowMode.Equal -> {
                val each = (constraints.maxWidth - gap * (measurables.size - 1)) / max(1, measurables.size)
                // Equal columns, unless one child needs more than its share: then the spare width is split evenly.
                if (natural.all { it <= each }) {
                    List(measurables.size) { each }
                } else {
                    val spare = (constraints.maxWidth - gap * (measurables.size - 1) - natural.sum()) / measurables.size
                    natural.map { it + spare }
                }
            }

            FitRowMode.LeadingFill -> {
                val others = natural.drop(1)
                listOf(constraints.maxWidth - others.sum() - gap * others.size) + others
            }
        }
    // A Measurable can be measured once, so the shared height comes from the intrinsics.
    val sharedHeight =
        if (equalHeight) measurables.mapIndexed { i, m -> m.maxIntrinsicHeight(widths[i]) }.maxOrNull() else null
    val placeables =
        measurables.mapIndexed { i, m ->
            m.measure(sharedHeight?.let { Constraints.fixed(widths[i], it) } ?: Constraints.fixedWidth(widths[i]))
        }
    val height = placeables.maxOfOrNull { it.height } ?: 0
    val width = placeables.sumOf { it.width } + gap * max(0, placeables.size - 1)
    return layout(max(width, constraints.minWidth), height) {
        var x = 0
        placeables.forEach {
            it.place(x, alignment.align(it.height, height))
            x += it.width + gap
        }
    }
}

private fun MeasureScope.layoutStacked(
    measurables: List<Measurable>,
    natural: List<Int>,
    mode: FitRowMode,
    constraints: Constraints,
    gap: Int,
): MeasureResult {
    val width = constraints.maxWidth
    val atEnd = { i: Int -> mode == FitRowMode.LeadingFill && i > 0 }
    val placeables =
        measurables.mapIndexed { i, m ->
            if (atEnd(i)) {
                m.measure(Constraints(maxWidth = minOf(natural[i], width)))
            } else {
                m.measure(Constraints.fixedWidth(width))
            }
        }
    val height = placeables.sumOf { it.height } + gap * max(0, placeables.size - 1)
    return layout(width, height) {
        var y = 0
        placeables.forEachIndexed { i, p ->
            p.place(if (atEnd(i)) width - p.width else 0, y)
            y += p.height + gap
        }
    }
}

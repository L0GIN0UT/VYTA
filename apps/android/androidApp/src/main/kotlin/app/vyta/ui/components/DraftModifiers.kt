package app.vyta.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

private val HatchStripeWidth = 2.dp
private val HatchPitch = 6.dp
private val DashLength = 6.dp
private val DashGap = 4.dp
private val DashedStrokeDefault = 1.5.dp
private const val HALF = 2f

/**
 * Grey diagonal hatch: the visual language of unconfirmed (draft) data.
 * Stripes run top-left to bottom-right at 45 degrees, 2 dp wide on a 6 dp pitch, matching the mockups.
 * Pass [shape] to clip the hatch to rounded segments.
 */
fun Modifier.vytaHatch(
    stripeColor: Color,
    backgroundColor: Color,
    shape: Shape = RoundedCornerShape(0.dp),
): Modifier =
    this
        .clip(shape)
        .drawBehind {
            drawRect(backgroundColor)
            val stripe = HatchStripeWidth.toPx()
            // Pitch is measured perpendicular to the stripes; along the x axis it is pitch * sqrt(2).
            val step = HatchPitch.toPx() * sqrt(HALF)
            // Overshoot vertically so butt caps never leave gaps at the top and bottom edges.
            val overshoot = stripe * HALF
            val length = size.height + overshoot * HALF
            var start = -size.height - overshoot
            while (start < size.width + overshoot) {
                drawLine(
                    color = stripeColor,
                    start = Offset(start, -overshoot),
                    end = Offset(start + length, size.height + overshoot),
                    strokeWidth = stripe,
                )
                start += step
            }
        }

/** Dashed outline for draft cards and chips ("not confirmed yet"). Path and stroke are cached per size. */
fun Modifier.vytaDashedBorder(
    color: Color,
    shape: Shape,
    width: Dp = DashedStrokeDefault,
): Modifier =
    this.drawWithCache {
        val strokeWidth = width.toPx()
        val stroke =
            Stroke(
                width = strokeWidth,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashLength.toPx(), DashGap.toPx())),
            )
        val inset = strokeWidth / HALF
        val inner = Size(size.width - strokeWidth, size.height - strokeWidth)
        val path =
            when (val outline = shape.createOutline(inner, layoutDirection, this)) {
                is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
            }
        onDrawBehind { translate(inset, inset) { drawPath(path, color, style = stroke) } }
    }

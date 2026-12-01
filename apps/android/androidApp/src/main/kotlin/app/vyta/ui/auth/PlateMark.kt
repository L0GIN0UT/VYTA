package app.vyta.ui.auth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

// Proportions of the F1_Welcome mark (250 dp square).
val PlateSize = 250.dp

/** The mark at large fonts: the copy under it needs the height more than the picture does. */
val PlateSizeCompact = 160.dp
private val RingWidth = 16.dp
private val RingInset = 20.dp
private val InnerRadius = 78.dp
private val InnerStroke = 1.5.dp
private val DraftDashOn = 3.dp
private val DraftDashOff = 5.dp
private val InnerDashOn = 4.dp
private val InnerDashOff = 5.dp
private val WordmarkHeight = 46.dp

private const val CONFIRMED_START = -90f
private const val CONFIRMED_SWEEP = 230f
private const val DRAFT_GAP = 8f
private const val DRAFT_SWEEP = 62f
private const val FULL_CIRCLE = 360f

/**
 * The welcome mark of the brand: a plate ring (track, a solid accent arc for what is confirmed, a dashed arc for
 * what still waits for a check), a dashed inner circle and the wordmark. Spoken as the brand name only; the wordmark
 * keeps its size whatever the font scale is, because it is part of the drawing.
 */
@Composable
fun PlateMark(modifier: Modifier = Modifier, plateSize: Dp = PlateSize) {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.welcome_brand_description)
    // Every measure of the drawing scales with the mark, so the proportions stay those of the board.
    val scale = plateSize / PlateSize
    val wordmarkSize = with(LocalDensity.current) { (WordmarkHeight * scale).toSp() }
    Box(
        modifier = modifier.size(plateSize).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(plateSize)) {
            val ring = (RingWidth * scale).toPx()
            val inset = (RingInset * scale).toPx()
            val topLeft = Offset(inset, inset)
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(colors.track, 0f, FULL_CIRCLE, false, topLeft, arcSize, style = Stroke(ring))
            drawArc(
                color = colors.accent,
                startAngle = CONFIRMED_START,
                sweepAngle = CONFIRMED_SWEEP,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(ring, cap = StrokeCap.Round),
            )
            val dashed =
                PathEffect.dashPathEffect(
                    floatArrayOf((DraftDashOn * scale).toPx(), (DraftDashOff * scale).toPx()),
                )
            drawArc(
                color = colors.hatch,
                startAngle = CONFIRMED_START + CONFIRMED_SWEEP + DRAFT_GAP,
                sweepAngle = DRAFT_SWEEP,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(ring, pathEffect = dashed),
            )
            drawInnerCircle(colors.hatch, (InnerRadius * scale).toPx(), scale)
        }
        Text(
            text = stringResource(R.string.welcome_wordmark),
            style =
                MaterialTheme.typography.displaySmall.copy(
                    fontSize = wordmarkSize,
                    fontWeight = FontWeight.ExtraBold,
                ),
            color = colors.ink,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

private fun DrawScope.drawInnerCircle(
    color: androidx.compose.ui.graphics.Color,
    radius: Float,
    scale: Float,
) {
    drawCircle(
        color = color,
        radius = radius,
        center = center,
        style =
            Stroke(
                (InnerStroke * scale).toPx(),
                pathEffect =
                    PathEffect.dashPathEffect(
                        floatArrayOf((InnerDashOn * scale).toPx(), (InnerDashOff * scale).toPx()),
                    ),
            ),
    )
}

@VytaPreviews
@Composable
private fun PlateMarkPreview() {
    VytaPreviewSurface { PlateMark() }
}

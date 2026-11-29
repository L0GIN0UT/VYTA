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
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

// Proportions of the F1_Welcome mark (250 dp square).
private val PlateSize = 250.dp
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
fun PlateMark(modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.welcome_brand_description)
    val wordmarkSize = with(LocalDensity.current) { WordmarkHeight.toSp() }
    Box(
        modifier = modifier.size(PlateSize).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(PlateSize)) {
            val ring = RingWidth.toPx()
            val inset = RingInset.toPx()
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
            val dashed = PathEffect.dashPathEffect(floatArrayOf(DraftDashOn.toPx(), DraftDashOff.toPx()))
            drawArc(
                color = colors.hatch,
                startAngle = CONFIRMED_START + CONFIRMED_SWEEP + DRAFT_GAP,
                sweepAngle = DRAFT_SWEEP,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(ring, pathEffect = dashed),
            )
            drawInnerCircle(colors.hatch, InnerRadius.toPx())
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

private fun DrawScope.drawInnerCircle(color: androidx.compose.ui.graphics.Color, radius: Float) {
    drawCircle(
        color = color,
        radius = radius,
        center = center,
        style =
            Stroke(
                InnerStroke.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(InnerDashOn.toPx(), InnerDashOff.toPx())),
            ),
    )
}

@VytaPreviews
@Composable
private fun PlateMarkPreview() {
    VytaPreviewSurface { PlateMark() }
}

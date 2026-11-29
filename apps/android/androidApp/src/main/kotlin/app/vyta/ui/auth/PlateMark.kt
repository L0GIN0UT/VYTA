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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme

private val PlateSize = 250.dp
private val RingWidth = 18.dp
private val InnerInset = 38.dp
private val InnerStroke = 2.dp
private val DashOn = 8.dp
private val DashOff = 8.dp
private val WordmarkSize = 46.sp

// Part of the plate that is "confirmed" (accent arc) and part that waits for a check (hatched arc), in degrees.
private const val CONFIRMED_START = -90f
private const val CONFIRMED_SWEEP = 200f
private const val DRAFT_GAP = 14f
private const val DRAFT_SWEEP = 110f
private const val FULL_CIRCLE = 360f

/**
 * The welcome mark of the brand: a plate ring (track, a solid accent arc for what is confirmed, a dashed arc for
 * what still waits for a check), a dashed inner circle and the wordmark. Decorative: it is spoken as the brand name.
 */
@Composable
fun PlateMark(modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.welcome_brand_description)
    Box(
        modifier = modifier.size(PlateSize).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(PlateSize)) {
            val ring = RingWidth.toPx()
            val inset = ring / 2
            val arcSize = Size(size.width - ring, size.height - ring)
            val topLeft = Offset(inset, inset)
            drawArc(colors.track, 0f, FULL_CIRCLE, false, topLeft, arcSize, style = Stroke(ring))
            drawArc(
                color = colors.accent,
                startAngle = CONFIRMED_START,
                sweepAngle = CONFIRMED_SWEEP,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(ring, cap = StrokeCap.Butt),
            )
            drawArc(
                color = colors.hatch,
                startAngle = CONFIRMED_START + CONFIRMED_SWEEP + DRAFT_GAP,
                sweepAngle = DRAFT_SWEEP,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style =
                    Stroke(
                        ring,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx())),
                    ),
            )
            val innerInset = InnerInset.toPx() + ring
            drawArc(
                color = colors.emptyLine,
                startAngle = 0f,
                sweepAngle = FULL_CIRCLE,
                useCenter = false,
                topLeft = Offset(innerInset, innerInset),
                size = Size(size.width - innerInset * 2, size.height - innerInset * 2),
                style =
                    Stroke(
                        InnerStroke.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx())),
                    ),
            )
        }
        Text(
            text = stringResource(R.string.welcome_wordmark),
            style =
                MaterialTheme.typography.displaySmall.copy(
                    fontSize = WordmarkSize,
                    fontWeight = FontWeight.ExtraBold,
                ),
            color = colors.ink,
        )
    }
}

@VytaPreviews
@Composable
private fun PlateMarkPreview() {
    VytaPreviewSurface { PlateMark() }
}

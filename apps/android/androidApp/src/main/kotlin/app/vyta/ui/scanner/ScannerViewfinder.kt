package app.vyta.ui.scanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val SCRIM_ALPHA = 0.62f
private val FrameMaxHeight = 200.dp
private val FrameMinAreaHeight = 160.dp
private val FrameInset = 45.dp
private val FrameCorner = 24.dp
private val CornerArm = 40.dp
private val CornerStroke = 4.dp
private val LineInset = 20.dp
private val LineHeight = 2.dp

/** The frame the code goes into. Reports its position so the scrim and the decoder use exactly this area. */
@Composable
internal fun Viewfinder(
    modifier: Modifier,
    cornerColor: Color,
    onBounds: (LayoutCoordinates) -> Unit,
) {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.scanner_viewfinder)
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(
                    min = FrameMinAreaHeight,
                ).padding(horizontal = FrameInset, vertical = VytaSpacing.S),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(minOf(FrameMaxHeight, maxHeight))
                    .onGloballyPositioned(onBounds)
                    .semantics { contentDescription = description }
                    .testTag(ScannerTags.VIEWFINDER)
                    .drawBehind { drawFrame(cornerColor, colors.accent) },
        )
    }
}

private fun DrawScope.drawFrame(corner: Color, line: Color) {
    val radius = FrameCorner.toPx()
    val arm = CornerArm.toPx()
    val stroke = CornerStroke.toPx()
    val half = stroke / 2
    val w = size.width
    val h = size.height
    val style = Stroke(width = stroke, cap = StrokeCap.Butt)
    listOf(
        Triple(Offset(half, half), 1f, 1f),
        Triple(Offset(w - half, half), -1f, 1f),
        Triple(Offset(half, h - half), 1f, -1f),
        Triple(Offset(w - half, h - half), -1f, -1f),
    ).forEach { (c, dx, dy) ->
        val path =
            Path().apply {
                moveTo(c.x + dx * arm, c.y)
                lineTo(c.x + dx * radius, c.y)
                quadraticTo(c.x, c.y, c.x, c.y + dy * radius)
                lineTo(c.x, c.y + dy * arm)
            }
        drawPath(path, corner, style = style)
    }
    val inset = LineInset.toPx()
    drawRoundRect(
        color = line,
        topLeft = Offset(inset, h / 2 - LineHeight.toPx() / 2),
        size = Size(w - 2 * inset, LineHeight.toPx()),
        cornerRadius = CornerRadius(LineHeight.toPx() / 2),
    )
}

/** Darkens everything but the frame, so the eye (and the decoder's crop) goes to the right place. */
@Composable
internal fun ViewfinderScrim(frame: Rect) {
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA)
    val radius = FrameCorner
    Canvas(Modifier.fillMaxSize()) {
        val hole = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(radius.toPx()))) }
        clipPath(hole, clipOp = ClipOp.Difference) { drawRect(scrim) }
    }
}

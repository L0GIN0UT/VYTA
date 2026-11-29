package app.vyta.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/** WCAG 2.x AA for normal text. */
const val MIN_TEXT_CONTRAST = 4.5

/** WCAG 2.x non-text contrast (borders, graphical objects) and large text. */
const val MIN_GRAPHIC_CONTRAST = 3.0

private const val LUMINANCE_OFFSET = 0.05

/** WCAG contrast ratio, in 1.0..21.0. Colors must be opaque. */
fun contrastRatio(a: Color, b: Color): Double {
    val la = a.luminance().toDouble()
    val lb = b.luminance().toDouble()
    return (max(la, lb) + LUMINANCE_OFFSET) / (min(la, lb) + LUMINANCE_OFFSET)
}

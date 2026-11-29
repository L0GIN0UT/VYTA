package app.vyta.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Corner radii from the approved mockups: cards 24-28, buttons 20-24, chips 12. */
object VytaRadius {
    val Chip: Dp = 12.dp
    val Control: Dp = 16.dp
    val Button: Dp = 20.dp
    val Card: Dp = 24.dp
    val CardLarge: Dp = 28.dp
    val Sheet: Dp = 28.dp
    val ProgressOuter: Dp = 7.dp
    val ProgressInner: Dp = 3.dp
    val ProgressTrack: Dp = 2.dp
}

object VytaShapes {
    val Chip = RoundedCornerShape(VytaRadius.Chip)
    val Control = RoundedCornerShape(VytaRadius.Control)
    val Button = RoundedCornerShape(VytaRadius.Button)
    val Card = RoundedCornerShape(VytaRadius.Card)
    val CardLarge = RoundedCornerShape(VytaRadius.CardLarge)
    val SheetTop = RoundedCornerShape(topStart = VytaRadius.Sheet, topEnd = VytaRadius.Sheet)
}

internal val VytaMaterialShapes =
    Shapes(
        extraSmall = VytaShapes.Chip,
        small = VytaShapes.Control,
        medium = VytaShapes.Button,
        large = VytaShapes.Card,
        extraLarge = VytaShapes.CardLarge,
    )

object VytaSpacing {
    val Xs: Dp = 4.dp
    val S: Dp = 8.dp
    val M: Dp = 12.dp
    val L: Dp = 16.dp
    val Xl: Dp = 20.dp
    val Xxl: Dp = 24.dp

    /** Horizontal screen inset. */
    val Screen: Dp = L

    /** Minimum size of any tappable element (Android guideline). */
    val MinTouchTarget: Dp = 48.dp
    val ButtonLarge: Dp = 56.dp
    val ButtonMedium: Dp = 48.dp

    /** Docked action row (scan / photo / search). */
    val ButtonDock: Dp = 52.dp
}

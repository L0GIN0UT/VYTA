package app.vyta.ui.components

import androidx.compose.ui.unit.Dp
import app.vyta.ui.theme.VytaSpacing

/** Large (56 dp) is the screen's main action; Medium (48 dp) is for secondary placement (docks, sheets). */
enum class VytaButtonSize(
    val height: Dp,
) {
    Large(VytaSpacing.ButtonLarge),
    Medium(VytaSpacing.ButtonMedium),
}

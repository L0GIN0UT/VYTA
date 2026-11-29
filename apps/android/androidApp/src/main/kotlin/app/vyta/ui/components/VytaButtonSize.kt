package app.vyta.ui.components

import androidx.compose.ui.unit.Dp
import app.vyta.ui.theme.VytaSpacing

/** Large (56 dp): the screen's main action. Medium (48 dp): sheets, inline. Dock (52 dp): scan/photo/search row. */
enum class VytaButtonSize(
    val height: Dp,
) {
    Large(VytaSpacing.ButtonLarge),
    Medium(VytaSpacing.ButtonMedium),
    Dock(VytaSpacing.ButtonDock),
}

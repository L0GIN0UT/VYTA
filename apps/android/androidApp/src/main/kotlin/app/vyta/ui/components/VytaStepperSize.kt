package app.vyta.ui.components

import androidx.compose.ui.unit.Dp
import app.vyta.ui.theme.VytaSpacing

/** Hero is the weight sheet (56 dp buttons, 64 sp number); Compact is for list rows (48 dp buttons). */
enum class VytaStepperSize(
    val buttonSize: Dp,
) {
    Hero(VytaSpacing.ButtonLarge),
    Compact(VytaSpacing.ButtonMedium),
}

package app.vyta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.rememberTextMeasurer
import app.vyta.ui.theme.VytaSpacing

/**
 * Whether the labelled steppers of the surrounding form are all stacked (label above the stepper) or all beside
 * it; null outside a form, where each stepper decides for itself. Rows of one form must look alike, so the
 * decision is made once for the whole form by [ProvideFormStacking].
 */
internal val LocalFormStacked = compositionLocalOf<Boolean?> { null }

/**
 * Stacks every labelled stepper in [content] if ANY of [labels] would not fit beside its stepper (measured at the
 * window width less the two screen insets), so that "Возраст" next to "Рост" never sit in different layouts.
 */
@Composable
fun ProvideFormStacking(labels: List<String>, content: @Composable () -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = formLabelStyle()
    val density = LocalDensity.current
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val slot = windowWidth - with(density) { (VytaSpacing.Screen * 2 + FormControlsWidth).roundToPx() }
    val stacked = labels.any { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width > slot }
    CompositionLocalProvider(LocalFormStacked provides stacked) { content() }
}

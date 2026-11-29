package app.vyta.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val MacroBarHeight = 4.dp
private val ColumnGap = 14.dp
private val LabelBarGap = 4.dp
private const val STACK_FONT_SCALE = 1.5f

/**
 * One macronutrient column.
 *
 * @param valueText consumed amount, formatted ("1 284").
 * @param ofText the plan part, formatted with unit ("из 2 550 г").
 * @param fraction consumed / plan, 0..1 (values outside are clamped).
 * @param description full spoken summary ("Углеводы: 1 284 из 2 550 граммов").
 */
@Immutable
data class VytaMacro(
    val label: String,
    val valueText: String,
    val ofText: String,
    val fraction: Float,
    val description: String,
)

/**
 * Proteins / fats / carbs under the day bar: three equal columns (label, value, thin monochrome bar).
 * Macros intentionally have no hues. At large font scales the columns stack so long words
 * ("Углеводы") never break mid-word.
 */
@Composable
fun VytaMacroRow(macros: List<VytaMacro>, modifier: Modifier = Modifier) {
    if (LocalDensity.current.fontScale >= STACK_FONT_SCALE) {
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            macros.forEach { MacroColumn(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
            macros.forEach { MacroColumn(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun MacroColumn(macro: VytaMacro, modifier: Modifier) {
    val colors = VytaTheme.colors
    val fraction by animateFloatAsState(macro.fraction.coerceIn(0f, 1f), vytaSpec(), label = "macro")
    val barShape = RoundedCornerShape(VytaRadius.ProgressTrack)
    Column(
        modifier = modifier.clearAndSetSemantics { contentDescription = macro.description },
        verticalArrangement = Arrangement.spacedBy(LabelBarGap),
    ) {
        Text(text = macro.label, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        VytaNumberText(value = macro.valueText, unit = macro.ofText)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(MacroBarHeight)
                    .clip(barShape)
                    .background(colors.track),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .clip(barShape)
                        .background(colors.macro),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun MacroRowPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            VytaMacroRow(
                listOf(
                    VytaMacro("Белки", "15", "из 141 г", 0.11f, "Белки: 15 из 141 граммов"),
                    VytaMacro("Жиры", "11", "из 63 г", 0.16f, "Жиры: 11 из 63 граммов"),
                    VytaMacro("Углеводы", "68", "из 255 г", 0.3f, "Углеводы: 68 из 255 граммов"),
                ),
            )
            VytaMacroRow(
                listOf(
                    VytaMacro("Белки", "128", "из 141 г", 0.91f, "Белки: 128 из 141 граммов"),
                    VytaMacro("Жиры", "94", "из 63 г", 1f, "Жиры: 94 из 63 граммов"),
                    VytaMacro("Углеводы", "1\u00A0284", "из 2\u00A0550 г", 0.5f, "Углеводы: 1 284 из 2 550 граммов"),
                ),
            )
        }
    }
}

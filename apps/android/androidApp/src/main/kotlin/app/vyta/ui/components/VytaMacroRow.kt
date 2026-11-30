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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val MacroBarHeight = 4.dp
private val ColumnGap = 14.dp
private val LabelBarGap = 6.dp
private const val STACK_FONT_SCALE = 1.3f

/**
 * One macronutrient column.
 *
 * @param valueText consumed amount, formatted ("1 284").
 * @param ofText the plan part, formatted with unit ("из 2 550 г").
 * @param fraction consumed / plan, 0..1 (values outside are clamped).
 * @param description full spoken summary, see [macroDescription].
 * @param hint an optional quiet line under the bar ("до нормы белка 13 г"); part of the same spoken node.
 */
@Immutable
data class VytaMacro(
    val label: String,
    val valueText: String,
    val ofText: String,
    val fraction: Float,
    val description: String,
    val hint: String? = null,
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
        macro.hint?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.sec) }
    }
}

/** "Белки: 15 из 141 грамма" with the plan amount declined for speech. */
@Composable
fun macroDescription(
    label: String,
    consumedGrams: Int,
    planGrams: Int,
): String =
    stringResource(R.string.macro_description, label, NumberFormat.integer(consumedGrams), spokenGramsOf(planGrams))

@Composable
private fun sampleMacro(
    label: String,
    consumed: Int,
    plan: Int,
    fraction: Float,
): VytaMacro =
    VytaMacro(
        label = label,
        valueText = NumberFormat.integer(consumed),
        ofText = "из " + NumberFormat.integer(plan) + " г",
        fraction = fraction,
        description = macroDescription(label, consumed, plan),
    )

@VytaPreviews
@Composable
private fun MacroRowPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            VytaMacroRow(
                listOf(
                    sampleMacro("Белки", 15, 141, 0.11f),
                    sampleMacro("Жиры", 11, 63, 0.16f),
                    sampleMacro("Углеводы", 68, 255, 0.3f),
                ),
            )
            VytaMacroRow(
                listOf(
                    sampleMacro("Белки", 128, 141, 0.91f),
                    sampleMacro("Жиры", 94, 63, 1f),
                    sampleMacro("Углеводы", 1284, 2550, 0.5f),
                ),
            )
        }
    }
}

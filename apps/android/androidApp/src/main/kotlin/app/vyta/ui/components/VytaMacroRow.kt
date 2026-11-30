package app.vyta.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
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
 * Proteins / fats / carbs under the day bar: equal columns (label, value, thin monochrome bar), the bars on one shared
 * line at the bottom whatever the values wrap to. Macros intentionally have no hues. The three stay in a row as long
 * as the longest unbreakable word of each fits ("Углеводы", "2 550"), else they stack, so nothing breaks mid-word.
 * A column's [VytaMacro.hint] is printed once under the whole row.
 */
@Composable
fun VytaMacroRow(macros: List<VytaMacro>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        FitRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalGap = ColumnGap,
            verticalGap = VytaSpacing.M,
            wrapping = true,
            equalHeight = true,
            verticalAlignment = Alignment.Top,
        ) {
            macros.forEach { MacroColumn(it) }
        }
        macros.mapNotNull { it.hint }.forEach {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
        }
    }
}

@Composable
private fun MacroColumn(macro: VytaMacro) {
    val colors = VytaTheme.colors
    val fraction by animateFloatAsState(macro.fraction.coerceIn(0f, 1f), vytaSpec(), label = "macro")
    val barShape = RoundedCornerShape(VytaRadius.ProgressTrack)
    Column(
        modifier = Modifier.clearAndSetSemantics { contentDescription = macro.description },
        verticalArrangement = Arrangement.spacedBy(LabelBarGap),
    ) {
        Text(text = macro.label, style = MaterialTheme.typography.bodySmall, color = colors.sec, softWrap = false)
        VytaNumberText(value = macro.valueText, unit = macro.ofText)
        // Takes the spare height of the tallest column, so every bar sits on the same line.
        Spacer(Modifier.weight(1f))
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
        ofText = "из\u00A0" + NumberFormat.integer(plan) + "\u00A0г",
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

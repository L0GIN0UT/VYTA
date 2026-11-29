package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * A figure with an optional unit ("420 ккал", "15 из 141 г"). Numbers are the hero:
 * the value uses [style] (tabular figures are on in every VYTA text style so digits do not jitter),
 * the unit is smaller, regular weight and secondary color. One Text, so it wraps and scales as a whole.
 */
@Composable
fun VytaNumberText(
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = VytaTheme.colors.ink,
    unitColor: Color = VytaTheme.colors.sec,
) {
    val unitStyle = MaterialTheme.typography.bodySmall
    Text(
        text =
            buildAnnotatedString {
                append(value)
                if (!unit.isNullOrEmpty()) {
                    append(' ')
                    withStyle(
                        SpanStyle(
                            color = unitColor,
                            fontSize = unitStyle.fontSize,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = unitStyle.letterSpacing,
                        ),
                    ) { append(unit) }
                }
            },
        style = style,
        color = color,
        modifier = modifier,
    )
}

/** Integer overload that applies Russian grouping (NBSP): 1730 -> "1 730". */
@Composable
fun VytaNumberText(
    value: Int,
    modifier: Modifier = Modifier,
    unit: String? = null,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = VytaTheme.colors.ink,
) = VytaNumberText(NumberFormat.integer(value), modifier, unit, style, color)

@VytaPreviews
@Composable
private fun NumberTextPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaNumberText(1730, unit = "ккал из 2 150", style = MaterialTheme.typography.displayLarge)
            VytaNumberText(420, unit = "ккал")
            VytaNumberText(15, unit = "из 141 г")
            VytaNumberText(12_345_678, unit = "ккал")
        }
    }
}

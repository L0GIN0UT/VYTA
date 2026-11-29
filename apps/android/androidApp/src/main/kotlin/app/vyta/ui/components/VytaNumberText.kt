package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.unit.sp
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val HeroMinFontSize = 36.sp

/**
 * A figure with an optional unit ("420 ккал", "15 из 141 г"). Numbers are the hero:
 * the value uses [style] (tabular figures are on in every VYTA text style so digits do not jitter),
 * the unit uses [unitStyle] in regular weight and the secondary color. One Text, so it scales as a whole.
 *
 * @param fitOneLine for hero numbers: keeps a single line and shrinks the value (down to 36 sp) instead of
 * breaking digits when the font scale is large.
 */
@Composable
fun VytaNumberText(
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    unitStyle: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = VytaTheme.colors.ink,
    unitColor: Color = VytaTheme.colors.sec,
    fitOneLine: Boolean = false,
) {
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
        maxLines = if (fitOneLine) 1 else Int.MAX_VALUE,
        softWrap = !fitOneLine,
        autoSize =
            if (fitOneLine) {
                TextAutoSize.StepBased(minFontSize = HeroMinFontSize, maxFontSize = style.fontSize)
            } else {
                null
            },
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
    unitStyle: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = VytaTheme.colors.ink,
    unitColor: Color = VytaTheme.colors.sec,
    fitOneLine: Boolean = false,
) = VytaNumberText(NumberFormat.integer(value), modifier, unit, style, unitStyle, color, unitColor, fitOneLine)

@VytaPreviews
@Composable
private fun NumberTextPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaNumberText(
                1730,
                unit = "ккал",
                style = MaterialTheme.typography.displayLarge,
                unitStyle = MaterialTheme.typography.bodyLarge,
                fitOneLine = true,
            )
            VytaNumberText(420, unit = "ккал")
            VytaNumberText(15, unit = "из 141 г")
            VytaNumberText(12_345_678, unit = "ккал")
        }
    }
}

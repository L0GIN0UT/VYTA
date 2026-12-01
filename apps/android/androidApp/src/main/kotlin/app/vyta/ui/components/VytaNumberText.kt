package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.unit.dp
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.heroAutoSize

private const val NBSP = '\u00A0'
private val HeroUnitGap = 10.dp

/**
 * A figure with an optional unit ("420 ккал", "15 из 141 г"). Numbers are the hero:
 * the value uses [style] (tabular figures are on in every VYTA text style so digits do not jitter),
 * the unit uses [unitStyle] in regular weight and the secondary color. One Text, so it scales as a whole.
 *
 * For hero numbers use [VytaHeroNumber]: it keeps the digits on one line and lets the unit wrap below.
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
) {
    Text(
        text =
            buildAnnotatedString {
                append(value)
                if (!unit.isNullOrEmpty()) {
                    append(NBSP) // no break between a figure and its unit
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
    unitStyle: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = VytaTheme.colors.ink,
    unitColor: Color = VytaTheme.colors.sec,
) = VytaNumberText(NumberFormat.integer(value), modifier, unit, style, unitStyle, color, unitColor)

/**
 * Hero figure ("1 730" + "ккал из 2 150"): the number stays on one line and shrinks down to
 * [HeroMinFontSize] before anything else gives; the unit is a separate text that sits on the number's
 * baseline and wraps below it when the font scale leaves no room (mockup: flex-wrap, gap 10).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VytaHeroNumber(
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.displayLarge,
    unitStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(HeroUnitGap),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Text(
            text = value,
            style = style,
            color = VytaTheme.colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = heroAutoSize(style),
            modifier = Modifier.alignByBaseline(),
        )
        Text(
            text = unit,
            style = unitStyle,
            color = VytaTheme.colors.sec,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

@VytaPreviews
@Composable
private fun NumberTextPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaHeroNumber(value = "1\u00A0730", unit = "ккал из 2\u00A0150")
            VytaHeroNumber(value = "12\u00A0345", unit = "ккал из 12\u00A0150")
            VytaNumberText(420, unit = "ккал")
            VytaNumberText(15, unit = "из 141 г")
            VytaNumberText(12_345_678, unit = "ккал")
        }
    }
}

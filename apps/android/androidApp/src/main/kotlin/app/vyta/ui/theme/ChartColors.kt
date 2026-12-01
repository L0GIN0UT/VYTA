@file:Suppress("MatchingDeclarationName") // the composable or the extension is the point of the file

package app.vyta.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Colours of chart marks. Every one is an existing token under a role name, so the charts follow the theme and the
 * contrast tests (marks >= 3:1, text >= 4.5:1 on the card) pin the whole set in one place. Charts sit on `surf`.
 *
 * Meaning never rests on hue alone: the trend is a line, weigh-ins are dots, the norm is a stepped line, a day over
 * the norm is an outlined part of its bar and today is an outlined bar with a soft fill.
 */
@Immutable
data class VytaChartColors(
    /** Raw weigh-in dots: quiet, the trend is the story. */
    val weighIn: Color,
    val trend: Color,
    val target: Color,
    /** The stepped norm line of the intake chart. */
    val norm: Color,
    val bar: Color,
    /** Outline of the part of a bar above the norm, and of today's bar. */
    val barOutline: Color,
    /** Fill of today's bar (the day is not finished). */
    val todayFill: Color,
    /** Decorative gridlines; the values are also in the table, so they are not held to the 3:1 rule. */
    val grid: Color,
    /** Halo under a line or a label so it stays readable over marks. */
    val halo: Color,
    val label: Color,
)

val VytaColors.chart: VytaChartColors
    get() =
        VytaChartColors(
            weighIn = line,
            trend = accent,
            target = sec,
            norm = ink,
            bar = accent,
            barOutline = accent,
            todayFill = accentSoft,
            grid = emptyLine,
            halo = surf,
            label = sec,
        )

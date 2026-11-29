package app.vyta.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.vyta.R

private const val WEIGHT_REGULAR = 400
private const val WEIGHT_MEDIUM = 500
private const val WEIGHT_SEMIBOLD = 600
private const val WEIGHT_BOLD = 700
private const val WEIGHT_EXTRABOLD = 800

private fun onestFont(weight: Int): Font =
    Font(
        resId = R.font.onest,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )

/** Onest (SIL OFL 1.1, Cyrillic) bundled as one variable font; weights 400..800 as in the mockups. */
val OnestFamily: FontFamily =
    FontFamily(
        onestFont(WEIGHT_REGULAR),
        onestFont(WEIGHT_MEDIUM),
        onestFont(WEIGHT_SEMIBOLD),
        onestFont(WEIGHT_BOLD),
        onestFont(WEIGHT_EXTRABOLD),
    )

/** Tabular figures so kcal and grams do not jitter while changing. */
private const val TABULAR_FIGURES = "tnum"

private fun style(
    size: TextUnit,
    weight: Int = WEIGHT_REGULAR,
    letterSpacing: TextUnit = 0.sp,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle =
    TextStyle(
        fontFamily = OnestFamily,
        fontWeight = FontWeight(weight),
        fontSize = size,
        letterSpacing = letterSpacing,
        lineHeight = lineHeight,
        fontFeatureSettings = TABULAR_FIGURES,
    )

internal val VytaTypography: Typography =
    Typography(
        // Hero number (remaining kcal, weight on the weight sheet).
        displayLarge = style(64.sp, WEIGHT_EXTRABOLD, (-1.9).sp, 64.sp),
        displayMedium = style(40.sp, WEIGHT_EXTRABOLD, (-1.2).sp, 44.sp),
        displaySmall = style(26.sp, WEIGHT_EXTRABOLD, (-0.6).sp, 30.sp),
        // Screen title.
        headlineLarge = style(26.sp, WEIGHT_EXTRABOLD, (-0.6).sp, 30.sp),
        headlineMedium = style(22.sp, WEIGHT_EXTRABOLD, (-0.4).sp, 28.sp),
        headlineSmall = style(20.sp, WEIGHT_BOLD, lineHeight = 26.sp),
        titleLarge = style(18.sp, WEIGHT_BOLD, lineHeight = 24.sp),
        // Card titles, list rows, numbers in rows.
        titleMedium = style(16.sp, WEIGHT_BOLD, lineHeight = 22.sp),
        titleSmall = style(15.sp, WEIGHT_BOLD, lineHeight = 20.sp),
        bodyLarge = style(16.sp, lineHeight = 22.sp),
        bodyMedium = style(15.sp, lineHeight = 21.sp),
        // Secondary text: 13 sp is the minimum for content text (12 sp is reserved for navigation labels).
        bodySmall = style(13.sp, lineHeight = 18.sp),
        // Primary button label.
        labelLarge = style(16.sp, WEIGHT_EXTRABOLD, lineHeight = 22.sp),
        // Chips, secondary buttons.
        labelMedium = style(14.sp, WEIGHT_BOLD, lineHeight = 20.sp),
        // Navigation labels.
        labelSmall = style(12.sp, WEIGHT_MEDIUM, lineHeight = 16.sp),
    )

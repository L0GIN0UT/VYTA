package app.vyta.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * VYTA palette "calm teal". Names mirror the approved mockup tokens (flow v6).
 *
 * Rules: one accent (teal), only for actions and progress; macros are monochrome ([macro]);
 * unconfirmed/draft data is grey ([hatch]); [error] is only for real input/network errors,
 * never for exceeding the calorie plan.
 */
@Immutable
data class VytaColors(
    val bg: Color,
    val surf: Color,
    val surf2: Color,
    val ink: Color,
    val sec: Color,
    /** Borders of interactive controls (>= 3:1 against surfaces). */
    val line: Color,
    /** Decorative borders of empty placeholders. */
    val emptyLine: Color,
    val track: Color,
    val accent: Color,
    /** Accent used for text/links on bg/surf; passes 4.5:1. */
    val accentText: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val hatch: Color,
    val macro: Color,
    val dockLine: Color,
    val error: Color,
    /** Snackbar container, text and action (inverse surface). */
    val snackBg: Color,
    val snackText: Color,
    val snackAction: Color,
    val isDark: Boolean,
)

val VytaLightColors =
    VytaColors(
        bg = Color(0xFFF0F2EF),
        surf = Color(0xFFFFFFFF),
        surf2 = Color(0xFFEEF0EE),
        ink = Color(0xFF15181A),
        sec = Color(0xFF5E646A),
        line = Color(0xFF7E858B),
        emptyLine = Color(0xFFCFD5D1),
        track = Color(0xFFDCE1DE),
        accent = Color(0xFF0E7C74),
        accentText = Color(0xFF0B706A),
        accentSoft = Color(0xFFDDEFEC),
        onAccent = Color(0xFFFFFFFF),
        hatch = Color(0xFF6E757B),
        macro = Color(0xFF3A4045),
        dockLine = Color(0xFFD5DAD7),
        error = Color(0xFFB3261E),
        snackBg = Color(0xFF262B2F),
        snackText = Color(0xFFF4F6F5),
        snackAction = Color(0xFF7FE0D4),
        isDark = false,
    )

val VytaDarkColors =
    VytaColors(
        bg = Color(0xFF0F1113),
        surf = Color(0xFF1A1D20),
        surf2 = Color(0xFF24282C),
        ink = Color(0xFFECEEEF),
        sec = Color(0xFFA3AAB0),
        line = Color(0xFF6A737A),
        emptyLine = Color(0xFF343A3F),
        track = Color(0xFF33393E),
        accent = Color(0xFF4FD1C1),
        accentText = Color(0xFF4FD1C1),
        accentSoft = Color(0xFF173734),
        onAccent = Color(0xFF06201D),
        hatch = Color(0xFF7D848C),
        macro = Color(0xFFC9CED2),
        dockLine = Color(0xFF3A4045),
        error = Color(0xFFF2B8B5),
        snackBg = Color(0xFFECEEEF),
        snackText = Color(0xFF15181A),
        snackAction = Color(0xFF0B706A),
        isDark = true,
    )

val LocalVytaColors = staticCompositionLocalOf { VytaLightColors }

// Error containers are not mockup tokens; derived tints that keep `error` text >= 4.5:1.
private val LightErrorContainer = Color(0xFFFBE9E7)
private val DarkErrorContainer = Color(0xFF4A1F1D)

/**
 * Maps VYTA tokens onto every Material 3 role so stock M3 components inherit the brand and never
 * fall back to the default purple palette. The Fixed roles are unused by this app and keep M3 defaults.
 */
internal fun VytaColors.toMaterialScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accentText,
        inversePrimary = snackAction,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = accentSoft,
        onSecondaryContainer = accentText,
        tertiary = accent,
        onTertiary = onAccent,
        tertiaryContainer = accentSoft,
        onTertiaryContainer = ink,
        background = bg,
        onBackground = ink,
        surface = surf,
        onSurface = ink,
        surfaceVariant = surf2,
        onSurfaceVariant = sec,
        surfaceTint = Color.Transparent,
        inverseSurface = snackBg,
        inverseOnSurface = snackText,
        error = error,
        onError = surf,
        errorContainer = if (isDark) DarkErrorContainer else LightErrorContainer,
        onErrorContainer = error,
        outline = line,
        outlineVariant = dockLine,
        scrim = Color.Black,
        surfaceBright = surf,
        surfaceDim = bg,
        surfaceContainerLowest = surf,
        surfaceContainerLow = surf,
        surfaceContainer = surf,
        surfaceContainerHigh = surf,
        surfaceContainerHighest = surf2,
    )
}

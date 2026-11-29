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
        isDark = true,
    )

val LocalVytaColors = staticCompositionLocalOf { VytaLightColors }

/** Maps VYTA tokens to the Material 3 scheme so stock M3 components inherit the brand. */
internal fun VytaColors.toMaterialScheme(): ColorScheme =
    if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = accentSoft,
            onPrimaryContainer = accentText,
            secondary = accent,
            onSecondary = onAccent,
            background = bg,
            onBackground = ink,
            surface = surf,
            onSurface = ink,
            surfaceVariant = surf2,
            onSurfaceVariant = sec,
            outline = line,
            outlineVariant = dockLine,
            error = error,
            onError = surf,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = accentSoft,
            onPrimaryContainer = accentText,
            secondary = accent,
            onSecondary = onAccent,
            background = bg,
            onBackground = ink,
            surface = surf,
            onSurface = ink,
            surfaceVariant = surf2,
            onSurfaceVariant = sec,
            outline = line,
            outlineVariant = dockLine,
            error = error,
            onError = surf,
        )
    }

package app.vyta.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import app.vyta.shared.settings.ThemeMode

/** Resolves the user's choice against the device setting. */
fun ThemeMode.isDark(systemDark: Boolean): Boolean =
    when (this) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

/** [VytaTheme] driven by the stored [ThemeMode]: switching it recomposes the whole app live. */
@Composable
fun VytaThemeHost(themeMode: ThemeMode, content: @Composable () -> Unit) {
    VytaTheme(darkTheme = themeMode.isDark(isSystemInDarkTheme()), content = content)
}

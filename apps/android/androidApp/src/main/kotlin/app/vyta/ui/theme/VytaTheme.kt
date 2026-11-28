package app.vyta.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Placeholder palette; real design tokens arrive in the design phase.
private val LightColors =
    lightColorScheme(
        primary = Color(0xFF2E7D32),
        onPrimary = Color(0xFFFFFFFF),
        background = Color(0xFFFCFDF7),
        onBackground = Color(0xFF1A1C19),
        surface = Color(0xFFFCFDF7),
        onSurface = Color(0xFF1A1C19),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFF81C784),
        onPrimary = Color(0xFF00390F),
        background = Color(0xFF1A1C19),
        onBackground = Color(0xFFE2E3DD),
        surface = Color(0xFF1A1C19),
        onSurface = Color(0xFFE2E3DD),
    )

@Composable
fun VytaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

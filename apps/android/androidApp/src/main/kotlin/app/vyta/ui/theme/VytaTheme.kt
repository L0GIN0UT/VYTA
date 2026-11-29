package app.vyta.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * VYTA theme: Material 3 base with the brand on top. Dynamic color is intentionally never used,
 * so the palette is identical on every device. Non-M3 tokens live in [VytaTheme.colors].
 */
@Composable
fun VytaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) VytaDarkColors else VytaLightColors
    val context = LocalContext.current
    val reduceMotion = remember(context) { context.animationsDisabled() }
    CompositionLocalProvider(
        LocalVytaColors provides colors,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialScheme(),
            typography = VytaTypography,
            shapes = VytaMaterialShapes,
            content = content,
        )
    }
}

object VytaTheme {
    val colors: VytaColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVytaColors.current
}

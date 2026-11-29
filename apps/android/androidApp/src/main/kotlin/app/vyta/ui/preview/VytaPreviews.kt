package app.vyta.ui.preview

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val PHONE_WIDTH_DP = 390
private const val LARGE_FONT_SCALE = 2f

/** Standard preview triple: light, dark, and 200% font scale (accessibility stress test). */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP)
@Preview(name = "Dark", widthDp = PHONE_WIDTH_DP, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, fontScale = LARGE_FONT_SCALE)
annotation class VytaPreviews

/** Wraps a preview in the theme on the screen background, so components render as in the app. */
@Composable
fun VytaPreviewSurface(content: @Composable () -> Unit) {
    VytaTheme {
        Surface(color = VytaTheme.colors.bg) {
            Column(modifier = Modifier.padding(VytaSpacing.L)) { content() }
        }
    }
}

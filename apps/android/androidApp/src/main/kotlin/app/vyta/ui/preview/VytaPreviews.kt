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

private const val SMALL_PHONE_WIDTH_DP = 360
private const val SMALL_PHONE_HEIGHT_DP = 840
private const val BIG_PHONE_WIDTH_DP = 412
private const val BIG_PHONE_HEIGHT_DP = 915
private const val MID_FONT_SCALE = 1.3f

/**
 * Real-device audit set: the owner's 360x840 phone and a 412x915 phone, each at font 1.0 / 1.3 / 2.0, with a fixed
 * height so a docked bottom bar sits where it does on a device. Used to look for glued or misaligned elements.
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "S360 f1.0", widthDp = SMALL_PHONE_WIDTH_DP, heightDp = SMALL_PHONE_HEIGHT_DP)
@Preview(
    name = "S360 f1.3",
    widthDp = SMALL_PHONE_WIDTH_DP,
    heightDp = SMALL_PHONE_HEIGHT_DP,
    fontScale = MID_FONT_SCALE,
)
@Preview(
    name = "S360 f2.0",
    widthDp = SMALL_PHONE_WIDTH_DP,
    heightDp = SMALL_PHONE_HEIGHT_DP,
    fontScale = LARGE_FONT_SCALE,
)
@Preview(
    name = "S360 dark",
    widthDp = SMALL_PHONE_WIDTH_DP,
    heightDp = SMALL_PHONE_HEIGHT_DP,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "L412 f1.0", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP)
@Preview(name = "L412 f1.3", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP, fontScale = MID_FONT_SCALE)
@Preview(name = "L412 f2.0", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP, fontScale = LARGE_FONT_SCALE)
annotation class VytaPhonePreviews

private const val TALL_HEIGHT_DP = 2000
private const val TALL_HEIGHT_MID_DP = 2500
private const val TALL_HEIGHT_LARGE_DP = 4200

/**
 * The whole of a long scrolling screen on a 360 dp phone in one frame (a fixed 840 dp height would show only the top),
 * to look at spacing between the groups that sit below the first screenful.
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Tall360 f1.0", widthDp = SMALL_PHONE_WIDTH_DP, heightDp = TALL_HEIGHT_DP)
@Preview(
    name = "Tall360 f1.3",
    widthDp = SMALL_PHONE_WIDTH_DP,
    heightDp = TALL_HEIGHT_MID_DP,
    fontScale = MID_FONT_SCALE,
)
@Preview(
    name = "Tall360 f2.0",
    widthDp = SMALL_PHONE_WIDTH_DP,
    heightDp = TALL_HEIGHT_LARGE_DP,
    fontScale = LARGE_FONT_SCALE,
)
annotation class VytaTallPreviews

/** Wraps a preview in the theme on the screen background, so components render as in the app. */
@Composable
fun VytaPreviewSurface(content: @Composable () -> Unit) {
    VytaTheme {
        Surface(color = VytaTheme.colors.bg) {
            Column(modifier = Modifier.padding(VytaSpacing.L)) { content() }
        }
    }
}

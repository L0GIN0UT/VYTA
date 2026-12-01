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
private const val OWNER_PHONE_WIDTH_DP = 360
private const val OWNER_PHONE_HEIGHT_DP = 840
private const val BIG_PHONE_WIDTH_DP = 412
private const val BIG_PHONE_HEIGHT_DP = 915
private const val MID_FONT_SCALE = 1.3f

/** Standard preview triple: light, dark, and 200% font scale (accessibility stress test). */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP)
@Preview(name = "Dark", widthDp = PHONE_WIDTH_DP, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, fontScale = LARGE_FONT_SCALE)
annotation class VytaPreviews

private const val SMALL_PHONE_WIDTH_DP = 360
private const val SMALL_PHONE_HEIGHT_DP = 840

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

/**
 * The two phones that matter (360 x 840 dp is the owner's, 412 x 915 dp a common large one) at 100, 130 and 200 %
 * font, light theme: for screens that must not overlap or clip anywhere on the way from a small phone to large text.
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "360 100%", widthDp = OWNER_PHONE_WIDTH_DP, heightDp = OWNER_PHONE_HEIGHT_DP)
@Preview(
    name = "360 130%",
    widthDp = OWNER_PHONE_WIDTH_DP,
    heightDp = OWNER_PHONE_HEIGHT_DP,
    fontScale = MID_FONT_SCALE,
)
@Preview(
    name = "360 200%",
    widthDp = OWNER_PHONE_WIDTH_DP,
    heightDp = OWNER_PHONE_HEIGHT_DP,
    fontScale = LARGE_FONT_SCALE,
)
@Preview(name = "412 100%", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP)
@Preview(name = "412 130%", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP, fontScale = MID_FONT_SCALE)
@Preview(name = "412 200%", widthDp = BIG_PHONE_WIDTH_DP, heightDp = BIG_PHONE_HEIGHT_DP, fontScale = LARGE_FONT_SCALE)
annotation class PhonePreviews

/**
 * The release matrix for a screen: both phones (360 x 840 dp, 412 x 915 dp) x font 100 / 130 / 200 % x light and dark.
 * Use it for screens that must not glue, overlap or clip anywhere.
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "360 100%", widthDp = 360, heightDp = 840)
@Preview(name = "360 100% dark", widthDp = 360, heightDp = 840, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "360 130%", widthDp = 360, heightDp = 840, fontScale = 1.3f)
@Preview(
    name = "360 130% dark",
    widthDp = 360,
    heightDp = 840,
    fontScale = 1.3f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "360 200%", widthDp = 360, heightDp = 840, fontScale = 2f)
@Preview(
    name = "360 200% dark",
    widthDp = 360,
    heightDp = 840,
    fontScale = 2f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "412 100%", widthDp = 412, heightDp = 915)
@Preview(name = "412 100% dark", widthDp = 412, heightDp = 915, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "412 130%", widthDp = 412, heightDp = 915, fontScale = 1.3f)
@Preview(
    name = "412 130% dark",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.3f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "412 200%", widthDp = 412, heightDp = 915, fontScale = 2f)
@Preview(
    name = "412 200% dark",
    widthDp = 412,
    heightDp = 915,
    fontScale = 2f,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
annotation class PhoneThemePreviews

/** Wraps a preview in the theme on the screen background, so components render as in the app. */
@Composable
fun VytaPreviewSurface(content: @Composable () -> Unit) {
    VytaTheme {
        Surface(color = VytaTheme.colors.bg) {
            Column(modifier = Modifier.padding(VytaSpacing.L)) { content() }
        }
    }
}

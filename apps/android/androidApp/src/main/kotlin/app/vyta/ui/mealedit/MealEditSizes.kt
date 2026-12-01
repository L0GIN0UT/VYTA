package app.vyta.ui.mealedit

import android.content.res.Configuration
import androidx.compose.ui.tooling.preview.Preview

private const val PHONE_SMALL_WIDTH = 360
private const val PHONE_SMALL_HEIGHT = 840
private const val PHONE_BIG_WIDTH = 412
private const val PHONE_BIG_HEIGHT = 915

/**
 * The sizes the editor is checked at: the owner's phone (360 x 840 dp) at 100, 130 and 200 % font and in the dark
 * theme, and a larger phone (412 x 915 dp) at 100 and 200 %.
 */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "360 100", widthDp = PHONE_SMALL_WIDTH, heightDp = PHONE_SMALL_HEIGHT)
@Preview(
    name = "360 dark",
    widthDp = PHONE_SMALL_WIDTH,
    heightDp = PHONE_SMALL_HEIGHT,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "360 130", widthDp = PHONE_SMALL_WIDTH, heightDp = PHONE_SMALL_HEIGHT, fontScale = 1.3f)
@Preview(name = "360 200", widthDp = PHONE_SMALL_WIDTH, heightDp = PHONE_SMALL_HEIGHT, fontScale = 2f)
@Preview(name = "412 100", widthDp = PHONE_BIG_WIDTH, heightDp = PHONE_BIG_HEIGHT)
@Preview(name = "412 200", widthDp = PHONE_BIG_WIDTH, heightDp = PHONE_BIG_HEIGHT, fontScale = 2f)
internal annotation class MealEditSizes

package app.vyta.ui.screenshot

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import sergio.sastre.composable.preview.scanner.android.AndroidComposablePreviewScanner
import sergio.sastre.composable.preview.scanner.android.AndroidPreviewInfo
import sergio.sastre.composable.preview.scanner.core.preview.ComposablePreview
import kotlin.test.assertTrue

/** One scanned `@Preview`, named so a failing screenshot is easy to find in the report and on disk. */
class PreviewCase(
    val preview: ComposablePreview<AndroidPreviewInfo>,
) {
    val id: String =
        listOf(
            preview.declaringClass.substringAfterLast('.').removeSuffix("Kt"),
            preview.methodName,
            preview.previewInfo.name.ifBlank { preview.previewIndex?.toString().orEmpty() },
        ).filter { it.isNotEmpty() }.joinToString("_").replace(Regex("[^A-Za-z0-9_]"), "_")

    override fun toString() = id
}

/**
 * Renders every `@Preview` under `app.vyta.ui` (light, dark and 200% font scale come from `@VytaPreviews`) and
 * compares it to the golden image in `src/test/screenshots`.
 *
 * Without a Roborazzi flag the render still runs (so a preview that crashes fails the build everywhere) but no
 * image is written or compared. Goldens are recorded and verified on Linux only (`recordRoborazziDebug` /
 * `verifyRoborazziDebug`, see the android workflow): text rendering differs per OS, so Windows-made images
 * would never match CI.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewScreenshotTest(
    private val case: PreviewCase,
) {
    @Test
    fun rendersAndMatchesTheGolden() {
        applyEnvironment(case.preview.previewInfo)
        captureRoboImage(filePath = "src/test/screenshots/${case.id}.png") { Render(case.preview) }
    }

    @Composable
    private fun Render(preview: ComposablePreview<AndroidPreviewInfo>) = preview()

    private fun applyEnvironment(info: AndroidPreviewInfo) {
        // "Remove animations": the theme then renders every loop (spinner, pulsing skeletons) static. Without it a
        // recording waits forever for a screen that never becomes idle, and frames would never match a golden.
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val night = info.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val qualifiers =
            listOfNotNull(
                // Russian, like the copy: plural forms ("15 минут") and 24 h clocks only render right in it. The
                // language qualifier has to come before the size ones.
                "ru",
                if (info.widthDp >
                    0
                ) {
                    "w${info.widthDp}dp"
                } else {
                    null
                },
                if (info.heightDp > 0) "h${info.heightDp}dp" else null,
                if (night) "night" else "notnight",
            )
        RuntimeEnvironment.setQualifiers("+" + qualifiers.joinToString("-"))
        RuntimeEnvironment.setFontScale(if (info.fontScale > 0f) info.fontScale else 1f)
    }

    companion object {
        @JvmStatic
        @Parameters(name = "{0}")
        fun cases(): List<Array<Any>> {
            val previews =
                AndroidComposablePreviewScanner()
                    .scanPackageTrees("app.vyta.ui")
                    .includePrivatePreviews()
                    .getPreviews()
            assertTrue(previews.isNotEmpty(), "no @Preview found under app.vyta.ui: the scanner is misconfigured")
            return previews.map { arrayOf(PreviewCase(it)) }
        }
    }
}

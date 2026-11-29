package app.vyta

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.ThemeMode
import app.vyta.testing.TestApp
import app.vyta.ui.theme.VytaDarkColors
import app.vyta.ui.theme.VytaLightColors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/**
 * The real activity on the real object graph (in-memory database, fake platform services): what the user sees
 * after the process starts, depending on the stored session and plan.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
    }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
    }

    private fun assertShown(
        @StringRes id: Int,
    ) {
        compose.waitUntil { compose.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertNotShown(
        @StringRes id: Int,
    ) = compose.onAllNodesWithText(text(id)).assertCountEquals(0)

    @Test
    fun launchesToTheAuthGraphWhenSignedOut() {
        TestApp.boot()

        launch()

        assertShown(R.string.auth_stub_title)
        assertNotShown(R.string.diary_stub_title)
    }

    @Test
    fun aRestoredSessionWithAPlanOpensTheDiaryWithoutShowingTheAuthGraph() {
        TestApp.storeSession()
        TestApp.savePlan()
        TestApp.boot()

        launch()

        assertShown(R.string.diary_stub_title)
        assertNotShown(R.string.auth_stub_title)
        assertNotShown(R.string.onboarding_stub_title)
    }

    @Test
    fun aRestoredSessionWithoutAPlanOpensOnboarding() {
        TestApp.storeSession()
        TestApp.boot()

        launch()

        assertShown(R.string.onboarding_stub_title)
        assertNotShown(R.string.auth_stub_title)
    }

    @Test
    fun theThemeSwitchesLiveWhenTheStoredSettingChanges() {
        TestApp.boot()
        launch()
        assertShown(R.string.auth_stub_title)
        assertEquals(VytaLightColors.bg.toArgb(), backgroundPixel())

        runBlocking { TestApp.get<SettingsStore>().setThemeMode(ThemeMode.DARK) }
        compose.waitForIdle()

        assertEquals(VytaDarkColors.bg.toArgb(), backgroundPixel())
    }

    /** Colour of the top-left pixel: the screen background, below the transparent system bars. */
    private fun backgroundPixel(): Int =
        compose
            .onRoot()
            .captureToImage()
            .asAndroidBitmap()
            .getPixel(1, 1)
}

package app.vyta.ui.theme

import android.content.Context
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.settings.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class VytaThemeHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val mode = mutableStateOf(ThemeMode.LIGHT)
    private val seen = mutableListOf<Color>()

    private fun host() {
        compose.setContent {
            VytaThemeHost(mode.value) {
                val background = VytaTheme.colors.bg
                SideEffect { seen += background }
            }
        }
    }

    @Test
    fun switchingTheModeRecomposesTheThemeLiveWithoutRecreatingAnything() {
        host()
        assertEquals(VytaLightColors.bg, seen.last())

        mode.value = ThemeMode.DARK
        compose.waitForIdle()
        assertEquals(VytaDarkColors.bg, seen.last())

        mode.value = ThemeMode.LIGHT
        compose.waitForIdle()
        assertEquals(VytaLightColors.bg, seen.last())
    }

    @Test
    fun systemModeFollowsTheDeviceNightSetting() {
        RuntimeEnvironment.setQualifiers("+night")
        mode.value = ThemeMode.SYSTEM
        host()
        assertEquals(VytaDarkColors.bg, seen.last())
    }

    @Test
    fun anExplicitChoiceOverridesTheDeviceSetting() {
        RuntimeEnvironment.setQualifiers("+night")
        mode.value = ThemeMode.LIGHT
        host()
        assertEquals(VytaLightColors.bg, seen.last())
    }

    @Test
    fun darkResolutionTable() {
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
    }

    @Test
    fun windowAndSplashColoursMatchTheDesignTokensInBothThemes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(VytaLightColors.bg.toArgbInt(), context.getColor(R.color.vyta_window_bg))
        assertEquals(VytaLightColors.accent.toArgbInt(), context.getColor(R.color.vyta_splash_icon))

        RuntimeEnvironment.setQualifiers("+night")
        val night = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(VytaDarkColors.bg.toArgbInt(), night.getColor(R.color.vyta_window_bg))
        assertEquals(VytaDarkColors.accent.toArgbInt(), night.getColor(R.color.vyta_splash_icon))
    }

    private fun Color.toArgbInt(): Int = toArgb()
}

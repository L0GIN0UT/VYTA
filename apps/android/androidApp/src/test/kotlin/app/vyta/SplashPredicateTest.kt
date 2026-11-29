package app.vyta

import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.settings.ThemeMode
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SplashPredicateTest {
    @Test
    fun theSplashStaysWhileTheSessionOrTheThemeIsUnknown() {
        assertTrue(MainActivity.keepSplash(AppDestination.Loading, ThemeMode.SYSTEM))
        assertTrue(MainActivity.keepSplash(AppDestination.Main, null))
        assertTrue(MainActivity.keepSplash(AppDestination.Loading, null))
    }

    @Test
    fun theSplashGoesOnceBothAreKnown() {
        listOf(AppDestination.Auth, AppDestination.Onboarding, AppDestination.Main).forEach {
            assertFalse(MainActivity.keepSplash(it, ThemeMode.DARK))
        }
    }
}

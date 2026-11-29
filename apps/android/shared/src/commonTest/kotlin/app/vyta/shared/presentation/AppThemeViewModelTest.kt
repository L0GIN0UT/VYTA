package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.presentation.app.AppThemeViewModel
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.ThemeMode
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppThemeViewModelTest {
    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    @Test
    fun reportsNothingUntilTheStoredModeIsKnownThenFollowsChangesLive() =
        runTest {
            val store = InMemorySettingsStore()
            val viewModel = AppThemeViewModel(store)

            viewModel.themeMode.test {
                // The first value is the stored one, never a made-up default that would flash the wrong theme.
                var current = awaitItem()
                if (current == null) current = awaitItem()
                assertEquals(ThemeMode.SYSTEM, current)

                store.setThemeMode(ThemeMode.DARK)
                assertEquals(ThemeMode.DARK, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
}

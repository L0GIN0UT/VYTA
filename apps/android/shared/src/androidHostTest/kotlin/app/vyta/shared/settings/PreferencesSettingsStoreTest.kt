package app.vyta.shared.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

class PreferencesSettingsStoreTest {
    /** In-memory DataStore: the file-backed one cannot rewrite its file on Windows hosts. */
    private class FakePrefsDataStore : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(state.value)
            state.value = next
            return next
        }
    }

    @Test
    fun defaultsFollowTheSystemThemeAndHideDetailedNutrients() =
        runTest {
            val store = PreferencesSettingsStore(FakePrefsDataStore())

            assertEquals(AppSettings(ThemeMode.SYSTEM, alwaysShowDetailedNutrients = false), store.settings.first())
        }

    @Test
    fun valuesRoundTripAndEachSettingIsIndependent() =
        runTest {
            val store = PreferencesSettingsStore(FakePrefsDataStore())

            store.setThemeMode(ThemeMode.DARK)
            store.setAlwaysShowDetailedNutrients(true)
            assertEquals(AppSettings(ThemeMode.DARK, true), store.settings.first())

            store.setThemeMode(ThemeMode.LIGHT)
            assertEquals(AppSettings(ThemeMode.LIGHT, true), store.settings.first())
        }

    @Test
    fun theCameraDeniedFlagIsStoredAndStartsOff() =
        runTest {
            val store = PreferencesSettingsStore(FakePrefsDataStore())
            assertEquals(false, store.settings.first().cameraDeniedWithoutRationale)

            store.setCameraDeniedWithoutRationale(true)

            assertEquals(true, store.settings.first().cameraDeniedWithoutRationale)
        }

    @Test
    fun anUnknownStoredThemeFallsBackToSystem() =
        runTest {
            val data = FakePrefsDataStore()
            data.edit { it[stringPreferencesKey("theme_mode")] = "SEPIA" }

            assertEquals(ThemeMode.SYSTEM, PreferencesSettingsStore(data).settings.first().themeMode)
        }

    @Test
    fun anUnreadableFileYieldsDefaultsInsteadOfFailing() =
        runTest {
            val broken =
                object : DataStore<Preferences> {
                    override val data: Flow<Preferences> = flow { throw IOException("corrupt") }

                    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                        throw IOException("corrupt")
                }

            assertEquals(AppSettings(), PreferencesSettingsStore(broken).settings.first())
        }

    @Test
    fun waterGoalAndRemindersRoundTripAndTheGoalIsClamped() =
        runTest {
            val store = PreferencesSettingsStore(FakePrefsDataStore())
            assertEquals(WaterGoal.DEFAULT_ML, store.settings.first().waterGoalMl)

            store.setWaterGoalMl(2500)
            assertEquals(2500, store.settings.first().waterGoalMl)
            store.setWaterGoalMl(99_000)
            assertEquals(WaterGoal.MAX_ML, store.settings.first().waterGoalMl)

            val reminders = ReminderSettings().withMeal("lunch", ReminderConfig(true, 13 * 60 + 30))
            store.setReminders(reminders)
            assertEquals(reminders, store.settings.first().reminders)
        }
}

package app.vyta.shared.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val SETTINGS_DATASTORE_NAME = "settings"

/**
 * Settings in their own DataStore file, deliberately separate from the encrypted session store: a settings
 * change must never touch (or be corrupted together with) the session, and nothing secret lives here.
 */
class PreferencesSettingsStore(
    private val dataStore: DataStore<Preferences>,
) : SettingsStore {
    private val themeKey = stringPreferencesKey("theme_mode")
    private val detailedKey = booleanPreferencesKey("always_show_detailed_nutrients")
    private val cameraDeniedKey = booleanPreferencesKey("camera_denied_without_rationale")
    private val waterGoalKey = intPreferencesKey("water_goal_ml")
    private val remindersKey = stringPreferencesKey("reminders")

    override val settings: Flow<AppSettings> =
        dataStore.data
            // An unreadable file is not worth a crash: show defaults, the next write replaces it.
            .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
            .map { prefs ->
                AppSettings(
                    themeMode =
                        prefs[themeKey]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                            ?: ThemeMode.SYSTEM,
                    alwaysShowDetailedNutrients = prefs[detailedKey] ?: false,
                    cameraDeniedWithoutRationale = prefs[cameraDeniedKey] ?: false,
                    waterGoalMl = prefs[waterGoalKey]?.let(WaterGoal::clamp) ?: WaterGoal.DEFAULT_ML,
                    reminders = ReminderSettings.decode(prefs[remindersKey]),
                )
            }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[themeKey] = mode.name }
    }

    override suspend fun setAlwaysShowDetailedNutrients(enabled: Boolean) {
        dataStore.edit { it[detailedKey] = enabled }
    }

    override suspend fun setCameraDeniedWithoutRationale(deniedWithoutRationale: Boolean) {
        dataStore.edit { it[cameraDeniedKey] = deniedWithoutRationale }
    }

    override suspend fun setWaterGoalMl(ml: Int) {
        dataStore.edit { it[waterGoalKey] = WaterGoal.clamp(ml) }
    }

    override suspend fun setReminders(reminders: ReminderSettings) {
        dataStore.edit { it[remindersKey] = reminders.encode() }
    }
}

fun createAndroidSettingsStore(context: Context): SettingsStore =
    PreferencesSettingsStore(
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { context.preferencesDataStoreFile(SETTINGS_DATASTORE_NAME) },
        ),
    )

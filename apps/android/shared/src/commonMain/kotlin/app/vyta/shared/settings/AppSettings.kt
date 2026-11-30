package app.vyta.shared.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Theme choice of the user; [SYSTEM] follows the device setting. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Device-local display preferences. Not synced and not tied to an account. */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Show fibre, sugar and salt next to the macros everywhere, not only on the product card. */
    val alwaysShowDetailedNutrients: Boolean = false,
    /**
     * The last camera request ended refused with no rationale (set from the permission result, cleared on a grant).
     * Android reports "never asked", "refused for good" and a dismissed dialog the same way, so the scanner only
     * trusts it once more before sending the user to the app settings.
     */
    val cameraDeniedWithoutRationale: Boolean = false,
    /**
     * Daily water goal. Device-local for now: neither the profile nor the plan payload carries it, and adding a
     * synced field is a schema decision for the sync contract (docs/api/sync.md).
     */
    val waterGoalMl: Int = WaterGoal.DEFAULT_ML,
    val reminders: ReminderSettings = ReminderSettings(),
)

/** Bounds of the water goal: 1 to 5 litres in glasses of 250 ml (the diary's "+250 мл" button). */
object WaterGoal {
    const val MIN_ML = 1000
    const val MAX_ML = 5000
    const val STEP_ML = 250
    const val DEFAULT_ML = 2000

    fun clamp(ml: Int): Int = ml.coerceIn(MIN_ML, MAX_ML)
}

interface SettingsStore {
    val settings: Flow<AppSettings>

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setAlwaysShowDetailedNutrients(enabled: Boolean)

    suspend fun setCameraDeniedWithoutRationale(deniedWithoutRationale: Boolean)

    /** Stored clamped to [WaterGoal] bounds. */
    suspend fun setWaterGoalMl(ml: Int)

    suspend fun setReminders(reminders: ReminderSettings)
}

/** Non-persistent store for tests and previews. */
class InMemorySettingsStore(
    initial: AppSettings = AppSettings(),
) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> get() = state

    override suspend fun setThemeMode(mode: ThemeMode) = state.update { it.copy(themeMode = mode) }

    override suspend fun setAlwaysShowDetailedNutrients(enabled: Boolean) =
        state.update { it.copy(alwaysShowDetailedNutrients = enabled) }

    override suspend fun setCameraDeniedWithoutRationale(deniedWithoutRationale: Boolean) =
        state.update { it.copy(cameraDeniedWithoutRationale = deniedWithoutRationale) }

    override suspend fun setWaterGoalMl(ml: Int) = state.update { it.copy(waterGoalMl = WaterGoal.clamp(ml)) }

    override suspend fun setReminders(reminders: ReminderSettings) = state.update { it.copy(reminders = reminders) }
}

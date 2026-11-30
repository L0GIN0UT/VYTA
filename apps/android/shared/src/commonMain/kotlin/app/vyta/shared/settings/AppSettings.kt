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
     * The system camera dialog was shown at least once. Android reports "never asked" and "refused for good" the
     * same way, so the scanner needs this to know when only the app settings can help.
     */
    val cameraDeniedWithoutRationale: Boolean = false,
)

interface SettingsStore {
    val settings: Flow<AppSettings>

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setAlwaysShowDetailedNutrients(enabled: Boolean)

    suspend fun setCameraDeniedWithoutRationale(asked: Boolean)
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

    override suspend fun setCameraDeniedWithoutRationale(asked: Boolean) =
        state.update { it.copy(cameraDeniedWithoutRationale = asked) }
}

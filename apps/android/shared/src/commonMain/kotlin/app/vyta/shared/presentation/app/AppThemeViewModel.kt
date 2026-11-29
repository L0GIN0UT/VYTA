package app.vyta.shared.presentation.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Theme choice for the root. Null until the stored value has been read, so the activity can keep the splash
 * screen up instead of flashing the system theme before switching to the saved one.
 */
class AppThemeViewModel(
    settings: SettingsStore,
) : ViewModel() {
    val themeMode: StateFlow<ThemeMode?> =
        settings.settings
            .map { it.themeMode }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

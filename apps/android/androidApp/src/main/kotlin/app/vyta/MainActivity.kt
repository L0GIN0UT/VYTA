package app.vyta

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.app.AppActionsViewModel
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.presentation.app.AppStartViewModel
import app.vyta.shared.presentation.app.AppThemeViewModel
import app.vyta.shared.settings.ThemeMode
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.ui.VytaApp
import app.vyta.ui.theme.VytaThemeHost
import app.vyta.ui.theme.isDark
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

class MainActivity : ComponentActivity() {
    companion object {
        /**
         * Test seam. Robolectric idles the main looper while a splash hold keeps vetoing the first draw, which
         * never ends; unit tests switch the hold off. Always true in the real app.
         */
        @VisibleForTesting
        internal var holdSplash = true

        /** The splash stays while the session is being restored or the stored theme is unknown. */
        @VisibleForTesting
        internal fun keepSplash(destination: AppDestination, themeMode: ThemeMode?): Boolean =
            destination == AppDestination.Loading || themeMode == null
    }

    // The splash stays until the session is restored and the stored theme is known, so the first frame is final.
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { holdSplash && !ready }
        super.onCreate(savedInstanceState)
        // Before setContent, so the very first frame is already edge-to-edge; the effect below re-applies it when
        // the chosen theme differs from the device one.
        enableEdgeToEdge()
        setContent {
            val appStart = koinViewModel<AppStartViewModel>()
            val destination by appStart.state.collectAsStateWithLifecycle()
            val online by koinInject<NetworkMonitor>().isOnline.collectAsStateWithLifecycle()
            val themeMode by koinViewModel<AppThemeViewModel>().themeMode.collectAsStateWithLifecycle()
            val messages = koinInject<UserMessages>()
            val actions = koinViewModel<AppActionsViewModel>()
            val mode = themeMode
            SideEffect { ready = !keepSplash(destination, mode) }
            val resolvedMode = mode ?: ThemeMode.SYSTEM
            val dark = resolvedMode.isDark(isSystemInDarkTheme())
            // System bars follow the chosen theme, not the device one.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
                onDispose {}
            }
            VytaThemeHost(resolvedMode) {
                VytaApp(
                    destination = if (mode == null) AppDestination.Loading else destination,
                    userMessages = messages.messages,
                    onUndoEntry = actions::undoEntry,
                    online = online,
                    onRestoringEvent = appStart::onEvent,
                )
            }
        }
    }
}

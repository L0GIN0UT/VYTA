package app.vyta.ui.messages

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import app.vyta.shared.presentation.UserMessage
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Snackbar in the inverse-surface tokens of the design system. */
@Composable
fun VytaSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    SnackbarHost(hostState = state, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            shape = VytaShapes.Control,
            containerColor = colors.snackBg,
            contentColor = colors.snackText,
            actionColor = colors.snackAction,
        )
    }
}

/** Shows each [messages] item once, one after another (a new one replaces the one on screen). */
@Composable
fun UserMessageEffect(messages: Flow<UserMessage>, state: SnackbarHostState) {
    val resources = LocalResources.current
    LaunchedEffect(messages, state) {
        messages.collect { message ->
            state.currentSnackbarData?.dismiss()
            // Launched, not awaited: showSnackbar suspends until the snackbar is gone, which would hold up the
            // next message and defeat "a new one replaces the one on screen".
            launch { state.showSnackbar(message.toText(resources)) }
        }
    }
}

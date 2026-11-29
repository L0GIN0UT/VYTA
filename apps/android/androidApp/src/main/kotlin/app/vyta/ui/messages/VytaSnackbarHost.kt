package app.vyta.ui.messages

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.vyta.shared.presentation.UserMessage
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private const val NEW_LINE_FONT_SCALE = 1.3f
private const val NEW_LINE_WIDTH_DP = 360

/** Snackbar in the inverse-surface tokens of the design system. */
@Composable
fun VytaSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    // A long message and its action do not fit one line at large fonts or on a narrow screen: action below.
    val actionOnNewLine =
        LocalDensity.current.fontScale >= NEW_LINE_FONT_SCALE ||
            LocalConfiguration.current.screenWidthDp < NEW_LINE_WIDTH_DP
    SnackbarHost(hostState = state, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            actionOnNewLine = actionOnNewLine,
            shape = VytaShapes.Control,
            containerColor = colors.snackBg,
            contentColor = colors.snackText,
            actionColor = colors.snackAction,
        )
    }
}

/**
 * Shows each [messages] item once while the UI is visible (a message that arrives in the background waits for the
 * next start). A new message replaces the one on screen and cancels its pending result. [onUndoEntry] is called
 * with the entry id when "Отменить" is pressed on a logged-entry message.
 */
@Composable
fun UserMessageEffect(
    messages: Flow<UserMessage>,
    state: SnackbarHostState,
    onUndoEntry: (String) -> Unit,
) {
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentUndo = rememberUpdatedState(onUndoEntry)
    LaunchedEffect(messages, state, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var showing: Job? = null
            messages.collect { message ->
                showing?.cancel()
                state.currentSnackbarData?.dismiss()
                // Launched, not awaited: showSnackbar suspends until the snackbar is gone, which would hold up the
                // next message.
                showing =
                    launch {
                        val action = message.actionLabel(resources)
                        val result =
                            state.showSnackbar(
                                message = message.toText(resources),
                                actionLabel = action,
                                duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                            )
                        if (result == SnackbarResult.ActionPerformed && message is UserMessage.EntryLogged) {
                            currentUndo.value(message.entryId)
                        }
                    }
            }
        }
    }
}

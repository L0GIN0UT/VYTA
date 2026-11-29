package app.vyta.ui.diary

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * What a screen-local snackbar says and, optionally, what its action does ([onAction] is "Отменить"). [confirmed]
 * marks a finished user action (water added, meal repeated, moved or copied): it gets the "confirm" haptic.
 */
internal class SnackSpec(
    val message: String,
    val actionLabel: String? = null,
    val confirmed: Boolean = false,
    val onAction: () -> Unit = {},
)

/**
 * Shows each effect of [effects] as a snackbar of [host] while the screen is visible. A newer effect replaces the one
 * on screen. Undo lives on the screen that caused it (ADR-0009: effects are for one-off UI such as snackbars), so
 * it never needs the app-level message mailbox.
 */
@Composable
internal fun <E> SnackbarEffects(
    effects: Flow<E>,
    host: SnackbarHostState,
    toSpec: (E) -> SnackSpec,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptics = LocalHapticFeedback.current
    val currentSpec = rememberUpdatedState(toSpec)
    LaunchedEffect(effects, host, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var showing: Job? = null
            effects.collect { effect ->
                showing?.cancel()
                host.currentSnackbarData?.dismiss()
                val spec = currentSpec.value(effect)
                if (spec.confirmed) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                // Launched, not awaited: showSnackbar suspends until the snackbar is gone.
                showing =
                    launch {
                        val result =
                            host.showSnackbar(
                                message = spec.message,
                                actionLabel = spec.actionLabel,
                                duration = spec.duration(),
                            )
                        if (result == SnackbarResult.ActionPerformed) spec.onAction()
                    }
            }
        }
    }
}

private fun SnackSpec.duration(): SnackbarDuration =
    if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short

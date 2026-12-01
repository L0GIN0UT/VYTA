@file:Suppress("MatchingDeclarationName") // the composable or the extension is the point of the file

package app.vyta.ui.progress

import android.content.res.Resources
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEffect
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.presentation.progress.NormFailure
import app.vyta.shared.presentation.progress.NormNotice
import app.vyta.shared.presentation.progress.NormSuggestionUiState
import app.vyta.shared.presentation.progress.NormSuggestionViewModel
import app.vyta.ui.components.BelowFloorSheet
import app.vyta.ui.components.NormDetailsSheet
import app.vyta.ui.diary.SnackSpec
import app.vyta.ui.diary.SnackbarEffects
import org.koin.compose.viewmodel.koinViewModel

/** What a screen needs to show the norm card: its state and a way to send what the user did. */
@Stable
class NormBinding(
    val state: NormSuggestionUiState,
    val onEvent: (NormEvent) -> Unit,
)

/**
 * Wires the new-norm card of a screen: the view model, its two sheets (below the floor, "Подробнее") and the
 * snackbars of what happened (accepted with "Отменить", kept, taken back, failed, "the norm changed meanwhile").
 * Shared by the diary and the progress screen, each with its own view model and snackbar host.
 */
@Composable
fun rememberNormBinding(host: SnackbarHostState, viewModel: NormSuggestionViewModel = koinViewModel()): NormBinding {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    // The effect of a keep arrives after the card already moved on, so the norm that was kept is noted when asked.
    var keptKcal by remember { mutableStateOf<Int?>(null) }
    val currentState = rememberUpdatedState(state)
    val onEvent: (NormEvent) -> Unit =
        remember(viewModel) {
            { event ->
                if (event == NormEvent.Keep) {
                    keptKcal = (currentState.value.card as? NormCardUi.Proposal)?.suggestion?.previousKcal
                }
                viewModel.onEvent(event)
            }
        }
    SnackbarEffects(viewModel.effects, host) { effect ->
        effect.toSpec(resources, keptKcal) { viewModel.onEvent(NormEvent.Undo(it)) }
    }
    StaleNotice(state.notice, host) { viewModel.onEvent(NormEvent.DismissNotice) }
    val proposal = (state.card as? NormCardUi.Proposal)?.suggestion
    if (proposal != null && state.belowFloorOpen) BelowFloorSheet(proposal, onEvent)
    if (proposal != null && state.detailsOpen) NormDetailsSheet(proposal) { onEvent(NormEvent.CloseDetails) }
    return remember(state, onEvent) { NormBinding(state, onEvent) }
}

@Composable
private fun StaleNotice(
    notice: NormNotice?,
    host: SnackbarHostState,
    onShown: () -> Unit,
) {
    val message = LocalResources.current.getString(R.string.norm_snack_stale)
    val shown = rememberUpdatedState(onShown)
    LaunchedEffect(notice) {
        if (notice == NormNotice.STALE_RECOMPUTED) {
            host.currentSnackbarData?.dismiss()
            host.showSnackbar(message)
            shown.value()
        }
    }
}

internal fun NormEffect.toSpec(
    resources: Resources,
    keptKcal: Int?,
    onUndo: (app.vyta.shared.weight.AcceptedNorm) -> Unit,
): SnackSpec =
    when (this) {
        is NormEffect.Accepted -> {
            SnackSpec(
                message =
                    resources.getString(
                        if (belowFloor) R.string.norm_snack_accepted_floor else R.string.norm_snack_accepted,
                        NumberFormat.integer(kcal),
                    ),
                actionLabel = resources.getString(R.string.action_undo),
                confirmed = true,
                onAction = { onUndo(undo) },
            )
        }

        is NormEffect.Kept -> {
            val date = resources.nextCheckText(nextCheck)
            SnackSpec(
                if (keptKcal != null) {
                    resources.getString(R.string.norm_snack_kept, NumberFormat.integer(keptKcal), date)
                } else {
                    resources.getString(R.string.norm_snack_kept_no_value, date)
                },
            )
        }

        NormEffect.UndoDone -> {
            SnackSpec(resources.getString(R.string.norm_snack_undone))
        }

        is NormEffect.Failed -> {
            SnackSpec(
                resources.getString(
                    when (reason) {
                        NormFailure.ACCEPT -> R.string.norm_snack_failed_accept
                        NormFailure.UNDO -> R.string.norm_snack_failed_undo
                        NormFailure.UNDO_STALE -> R.string.norm_snack_undo_stale
                    },
                ),
            )
        }
    }

private fun Resources.nextCheckText(date: kotlinx.datetime.LocalDate): String = longDate(date)

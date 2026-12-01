package app.vyta.ui.progress

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.vyta.R
import app.vyta.shared.common.DomainResult
import app.vyta.shared.presentation.progress.ProgressEffect
import app.vyta.shared.presentation.progress.ProgressViewModel
import app.vyta.shared.presentation.progress.UndoWeighInDelete
import app.vyta.ui.diary.SnackSpec
import app.vyta.ui.diary.SnackbarEffects
import app.vyta.ui.nav.ProgressRoute
import app.vyta.ui.nav.TabRoot
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.profile.ResumedEffects
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.settings.EditGoalRoute
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** The progress tab and the weigh-in sheet that opens over it (and over the diary). */
fun NavGraphBuilder.progressDestinations(navigator: VytaNavigator) {
    composable<ProgressRoute> { TabRoot { ProgressRoot(navigator) } }
    weighInDestination(navigator)
}

@Composable
private fun ProgressRoot(navigator: VytaNavigator, viewModel: ProgressViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val norm = rememberNormBinding(snackbar)
    val openSheet by rememberUpdatedState({ date: LocalDate? -> navigator.openWeighIn(date, edit = date != null) })
    ResumedEffects(viewModel.effects) { effect ->
        when (effect) {
            is ProgressEffect.ShowWeighIn -> openSheet(effect.date)
        }
    }
    WeighInUndoEffects(snackbar)
    ProgressContent(
        state = state,
        card = norm.state.card,
        normAccepting = norm.state.accepting,
        snackbarHost = snackbar,
        onEvent = viewModel::onEvent,
        onNormEvent = norm.onEvent,
        onEditGoal = { navigator.open(EditGoalRoute) },
    )
}

/**
 * After a weigh-in was deleted in the sheet, the screen that becomes visible again offers "Отменить" for the exact old
 * value. Shared by the progress screen and the diary, which both open the sheet; the undo is its own small use case,
 * so neither screen needs the other's view model for it.
 */
@Composable
internal fun WeighInUndoEffects(
    host: SnackbarHostState,
    outcomes: WeighInOutcomes = koinInject(),
    undoDelete: UndoWeighInDelete = koinInject(),
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    SnackbarEffects(outcomes.deleted, host) { undo ->
        SnackSpec(
            message = resources.getString(R.string.weigh_in_deleted, formatWeight(undo.weightKg)),
            actionLabel = resources.getString(R.string.action_undo),
            onAction = {
                scope.launch {
                    if (undoDelete(undo) is DomainResult.Failure) {
                        host.showSnackbar(resources.getString(R.string.weigh_in_undo_failed))
                    }
                }
            },
        )
    }
}

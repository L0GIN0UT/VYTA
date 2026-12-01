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
import app.vyta.shared.presentation.progress.IntakeChartUi
import app.vyta.shared.presentation.progress.ProgressEffect
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressViewModel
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
    WeighInOutcomeEffects(
        viewModel = viewModel,
        host = snackbar,
        onShowWeighIn = { date -> navigator.openWeighIn(date, edit = date != null) },
    )
    ProgressContent(
        state = state,
        card = norm.state.card,
        normAccepting = norm.state.accepting,
        snackbarHost = snackbar,
        onEvent = viewModel::onEvent,
        onNormEvent = norm.onEvent,
        onEditGoal = { navigator.open(EditGoalRoute) },
        currentNormKcal =
            (state.intake as? IntakeChartUi.Daily)?.normKcal ?: (state.intake as? IntakeChartUi.Weekly)?.normKcal,
    )
}

/**
 * What the weigh-in flow asks of the screen it sits over: open the sheet (progress only), and after a delete offer
 * "Отменить" for the exact old value. Shared by the progress screen and the diary, which both open the sheet.
 */
@Composable
internal fun WeighInOutcomeEffects(
    viewModel: ProgressViewModel,
    host: SnackbarHostState,
    onShowWeighIn: (LocalDate?) -> Unit,
    outcomes: WeighInOutcomes = koinInject(),
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onShowWeighIn)
    SnackbarEffects(outcomes.deleted, host) { undo ->
        SnackSpec(
            message = resources.getString(R.string.weigh_in_deleted, formatWeight(undo.weightKg)),
            actionLabel = resources.getString(R.string.action_undo),
            onAction = { viewModel.onEvent(ProgressEvent.UndoDelete(undo)) },
        )
    }
    ResumedEffects(viewModel.effects) { effect ->
        when (effect) {
            is ProgressEffect.ShowWeighIn -> {
                open(effect.date)
            }

            ProgressEffect.UndoFailed -> {
                scope.launch {
                    host.showSnackbar(
                        resources.getString(R.string.weigh_in_undo_failed),
                    )
                }
            }
        }
    }
}

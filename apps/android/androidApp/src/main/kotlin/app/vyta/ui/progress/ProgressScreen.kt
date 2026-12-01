package app.vyta.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.presentation.progress.ProgressEvent
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.ProgressTable
import app.vyta.shared.presentation.progress.ProgressUiState
import app.vyta.ui.components.NormCardContext
import app.vyta.ui.components.NormSuggestionCard
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.launch

private val HeaderMinHeight = 64.dp
private val HeaderStart = 20.dp

/**
 * The progress tab without a view model: everything it shows comes from [state] and [card]. The new-norm card is the
 * first thing, because it is the one thing here that asks for a decision; then the period, the weight, the intake
 * and the latest weigh-ins.
 */
@Composable
fun ProgressContent(
    state: ProgressUiState,
    card: NormCardUi,
    normAccepting: Boolean,
    snackbarHost: SnackbarHostState,
    onEvent: (ProgressEvent) -> Unit,
    onNormEvent: (NormEvent) -> Unit,
    onEditGoal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).testTag(ProgressTags.SCREEN),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp),
        ) {
            Text(
                text = stringResource(R.string.progress_title),
                style = MaterialTheme.typography.headlineLarge,
                color = VytaTheme.colors.ink,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = HeaderMinHeight)
                        .padding(start = HeaderStart, end = VytaSpacing.L, top = VytaSpacing.M)
                        .semantics { heading() },
            )
            Column(
                modifier = Modifier.padding(horizontal = VytaSpacing.Screen),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp),
            ) {
                NormSuggestionCard(
                    card = card,
                    context = NormCardContext.PROGRESS,
                    accepting = normAccepting,
                    onEvent = onNormEvent,
                    onEditGoal = onEditGoal,
                )
                RangeSegment(state.range) { onEvent(ProgressEvent.SelectRange(it)) }
                WeightBlock(state, onEvent)
                IntakeBlock(state, onEvent)
                if (state.history.rows.isNotEmpty()) {
                    HistoryBlock(
                        history = state.history,
                        onOpen = { onEvent(ProgressEvent.OpenWeighIn(it)) },
                        onAll = {
                            // All weigh-ins: the whole history as the table of the weight block, expanded, on top.
                            onEvent(ProgressEvent.SelectRange(ProgressRange.ALL))
                            if (!state.weightTable.shown) onEvent(ProgressEvent.ToggleTable(ProgressTable.WEIGHT))
                            onEvent(ProgressEvent.ExpandTable(ProgressTable.WEIGHT))
                            scope.launch { scroll.animateScrollTo(0) }
                        },
                    )
                }
                Box(modifier = Modifier.padding(bottom = VytaSpacing.Xxl))
            }
        }
        VytaSnackbarHost(
            state = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomObstruction.current.height),
        )
    }
}

@Composable
private fun RangeSegment(selected: ProgressRange, onSelect: (ProgressRange) -> Unit) {
    val resources = LocalResources.current
    VytaRadioChipRow(label = stringResource(R.string.progress_period_group), modifier = Modifier.fillMaxWidth()) {
        ProgressRange.entries.forEach { range ->
            val spoken = resources.periodSpoken(range)
            VytaRadioChip(
                text = stringResource(range.labelRes()),
                selected = range == selected,
                onClick = { onSelect(range) },
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { contentDescription = spoken }
                        .testTag(ProgressTags.range(range)),
            )
        }
    }
}

private fun ProgressRange.labelRes(): Int =
    when (this) {
        ProgressRange.WEEK -> R.string.progress_range_week
        ProgressRange.MONTH -> R.string.progress_range_month
        ProgressRange.QUARTER -> R.string.progress_range_quarter
        ProgressRange.ALL -> R.string.progress_range_all
    }

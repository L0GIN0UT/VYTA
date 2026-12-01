@file:Suppress("MagicNumber") // sample data of previews is literal by nature

package app.vyta.ui.progress

import androidx.compose.runtime.Composable
import app.vyta.shared.presentation.progress.DateChoice
import app.vyta.shared.presentation.progress.JumpWarning
import app.vyta.shared.presentation.progress.SecondaryLine
import app.vyta.shared.presentation.progress.TrendConsequence
import app.vyta.shared.presentation.progress.WeighInError
import app.vyta.shared.presentation.progress.WeighInUiState
import app.vyta.shared.presentation.progress.WeightPrefill
import app.vyta.shared.weight.WeightEntry
import app.vyta.ui.settings.SheetPreviewFrame
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

private val Today = LocalDate(2026, 12, 1)

private fun base(
    weight: Double? = 79.8,
    date: LocalDate = Today,
    choice: DateChoice = DateChoice.TODAY,
) = WeighInUiState(
    loading = false,
    today = Today,
    date = date,
    dateChoice = choice,
    weightKg = weight,
    prefill = WeightPrefill.LAST_WEIGH_IN,
    consequence = TrendConsequence.Moves(80.4, 80.3),
    secondary = SecondaryLine.DiffFromLast(-0.3, 80.1, LocalDate(2026, 11, 30)),
)

@Composable
private fun SheetPreview(state: WeighInUiState, fixedDate: Boolean = false) {
    VytaTheme { SheetPreviewFrame { WeighInSheetBody(state, fixedDate, onEvent = {}) } }
}

@ProgressPreviews
@Composable
private fun WeighInNewPreview() = SheetPreview(base())

@ProgressPreviews
@Composable
private fun WeighInPastDayPreview() =
    SheetPreview(base(weight = 80.0, date = LocalDate(2026, 11, 28), choice = DateChoice.OTHER))

@ProgressPreviews
@Composable
private fun WeighInEditPreview() {
    val existing = WeightEntry(LocalDate(2026, 11, 25), 80.4, 0L, 0L)
    SheetPreview(
        base(weight = 80.2, date = existing.date, choice = DateChoice.OTHER).copy(
            existing = existing,
            consequence = TrendConsequence.Unchanged(80.4),
            secondary = SecondaryLine.Replaces(80.4),
        ),
        fixedDate = true,
    )
}

@ProgressPreviews
@Composable
private fun WeighInJumpPreview() = SheetPreview(base(weight = 84.3).copy(jumpWarning = JumpWarning(80.1, 4.2)))

@ProgressPreviews
@Composable
private fun WeighInInvalidPreview() =
    SheetPreview(base(weight = null).copy(input = "28", consequence = TrendConsequence.None, secondary = null))

@ProgressPreviews
@Composable
private fun WeighInFirstPreview() =
    SheetPreview(
        base(weight = 80.4).copy(
            prefill = WeightPrefill.PROFILE,
            consequence = TrendConsequence.Starts(80.4),
            secondary = null,
            error = WeighInError.SAVE_FAILED,
        ),
    )

@file:Suppress("MagicNumber", "TooManyFunctions") // previews: one small function per state, literal sample figures

package app.vyta.ui.progress

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.ProgressRange
import app.vyta.shared.presentation.progress.TableState
import app.vyta.shared.presentation.progress.WeightChartUi
import app.vyta.shared.weight.WeightPoint
import app.vyta.ui.components.BelowFloorContent
import app.vyta.ui.components.NormCardContext
import app.vyta.ui.components.NormDetailsContent
import app.vyta.ui.components.NormSuggestionCard
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.settings.SheetPreviewFrame
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val PHONE_WIDTH_DP = 390
private const val SMALL_PHONE_WIDTH_DP = 360
private const val CARD_HEIGHT_DP = 700
private const val CARD_HEIGHT_MID_DP = 900
private const val CARD_HEIGHT_LARGE_DP = 1400
private const val SHEET_HEIGHT_DP = 1000
private const val SHEET_HEIGHT_MID_DP = 1400
private const val SHEET_HEIGHT_LARGE_DP = 3000
private const val SCREEN_HEIGHT_DP = 1900
private const val SCREEN_HEIGHT_MID_DP = 2400
private const val SCREEN_HEIGHT_LARGE_DP = 4200
private const val MID_FONT_SCALE = 1.3f
private const val LARGE_FONT_SCALE = 2f

/** Light, dark, font 130 % and font 200 % of a component: what the progress boards are checked at. */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP, heightDp = CARD_HEIGHT_DP)
@Preview(name = "Dark", widthDp = PHONE_WIDTH_DP, heightDp = CARD_HEIGHT_DP, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 130%", widthDp = PHONE_WIDTH_DP, heightDp = CARD_HEIGHT_MID_DP, fontScale = MID_FONT_SCALE)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, heightDp = CARD_HEIGHT_LARGE_DP, fontScale = LARGE_FONT_SCALE)
@Preview(name = "360 dp", widthDp = SMALL_PHONE_WIDTH_DP, heightDp = CARD_HEIGHT_DP)
annotation class ProgressPreviews

/** Sheets: a fixed height tall enough that the content is whole even at 200 % font (a sheet fills its frame). */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP, heightDp = SHEET_HEIGHT_DP)
@Preview(name = "Dark", widthDp = PHONE_WIDTH_DP, heightDp = SHEET_HEIGHT_DP, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Font 130%", widthDp = PHONE_WIDTH_DP, heightDp = SHEET_HEIGHT_MID_DP, fontScale = MID_FONT_SCALE)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, heightDp = SHEET_HEIGHT_LARGE_DP, fontScale = LARGE_FONT_SCALE)
@Preview(name = "360 dp", widthDp = SMALL_PHONE_WIDTH_DP, heightDp = SHEET_HEIGHT_DP)
annotation class ProgressSheetPreviews

/** The same four for the whole scrolling screen, tall enough to show every block in one frame. */
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.FUNCTION)
@Preview(name = "Light", widthDp = PHONE_WIDTH_DP, heightDp = SCREEN_HEIGHT_DP)
@Preview(
    name = "Dark",
    widthDp = PHONE_WIDTH_DP,
    heightDp = SCREEN_HEIGHT_DP,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Preview(name = "Font 130%", widthDp = PHONE_WIDTH_DP, heightDp = SCREEN_HEIGHT_MID_DP, fontScale = MID_FONT_SCALE)
@Preview(name = "Font 200%", widthDp = PHONE_WIDTH_DP, heightDp = SCREEN_HEIGHT_LARGE_DP, fontScale = LARGE_FONT_SCALE)
annotation class ProgressScreenPreviews

@Composable
private fun ScreenPreview(
    state: app.vyta.shared.presentation.progress.ProgressUiState,
    card: NormCardUi = NormSamples.nextCheck,
) {
    VytaTheme {
        ProgressContent(
            state = state,
            card = card,
            normAccepting = false,
            snackbarHost = remember { SnackbarHostState() },
            onEvent = {},
            onNormEvent = {},
            onEditGoal = {},
        )
    }
}

@ProgressScreenPreviews
@Composable
private fun ProgressMonthPreview() = ScreenPreview(ProgressSamples.state(), NormSamples.down(null))

@ProgressScreenPreviews
@Composable
private fun ProgressWeekPreview() = ScreenPreview(ProgressSamples.state(ProgressRange.WEEK))

@ProgressScreenPreviews
@Composable
private fun ProgressQuarterWeeklyPreview() = ScreenPreview(ProgressSamples.state(ProgressRange.QUARTER))

@ProgressScreenPreviews
@Composable
private fun ProgressAllTimePreview() = ScreenPreview(ProgressSamples.state(ProgressRange.ALL), NormSamples.fine)

@ProgressScreenPreviews
@Composable
private fun ProgressTablePreview() =
    ScreenPreview(ProgressSamples.state(weightTable = TableState(true), intakeTable = TableState(true)))

@ProgressScreenPreviews
@Composable
private fun ProgressTableExpandedPreview() =
    ScreenPreview(
        ProgressSamples.state(weightTable = TableState(true, true), intakeTable = TableState(true, true)),
        NormSamples.fewWeighIns,
    )

@ProgressScreenPreviews
@Composable
private fun ProgressEmptyPreview() =
    ScreenPreview(
        ProgressSamples.state(
            weight = WeightChartUi.Empty(profileWeightKg = 80.4),
            intake = app.vyta.shared.presentation.progress.IntakeChartUi.Empty,
            history =
                app.vyta.shared.presentation.progress
                    .HistoryUi(),
        ),
        NormSamples.fewWeighIns,
    )

@ProgressScreenPreviews
@Composable
private fun ProgressSingleWeighInPreview() {
    val only = listOf(WeightPoint(ProgressSamples.day(1), 80.4, 80.4))
    ScreenPreview(
        ProgressSamples.state(
            weight = ProgressSamples.series(only),
            history = ProgressSamples.history(ProgressSamples.entries(1)),
        ),
        NormSamples.fewDays,
    )
}

@ProgressScreenPreviews
@Composable
private fun ProgressGapPreview() {
    val entries = ProgressSamples.entries(count = 40, skipGapDays = 1..12)
    ScreenPreview(ProgressSamples.state(weight = ProgressSamples.weightIn(ProgressRange.MONTH, entries)))
}

@ProgressScreenPreviews
@Composable
private fun ProgressOutlierDayPreview() =
    ScreenPreview(
        ProgressSamples.state(intake = ProgressSamples.dailyIntake(ProgressSamples.intakeDays(30, outlierAt = 3))),
    )

@ProgressScreenPreviews
@Composable
private fun ProgressOutOfRangePreview() {
    val latest = ProgressSamples.points().last()
    ScreenPreview(ProgressSamples.state(range = ProgressRange.WEEK, weight = WeightChartUi.OutOfRange(latest)))
}

// --- The norm card and its sheets ----------------------------------------------------------------------------------

@Composable
private fun CardPreview(card: NormCardUi, context: NormCardContext = NormCardContext.PROGRESS) {
    VytaPreviewSurface {
        NormSuggestionCard(
            card = card,
            context = context,
            accepting = false,
            onEvent = {},
            onEditGoal = {},
            modifier = Modifier,
        )
    }
}

@ProgressPreviews
@Composable
private fun NormProposalDownPreview() = CardPreview(NormSamples.down())

@ProgressPreviews
@Composable
private fun NormProposalUpPreview() = CardPreview(NormSamples.up())

@ProgressPreviews
@Composable
private fun NormProposalFloorPreview() = CardPreview(NormSamples.floor())

@ProgressPreviews
@Composable
private fun NormProposalFloorHoldPreview() = CardPreview(NormSamples.floorHold())

@ProgressPreviews
@Composable
private fun NormProposalFastPacePreview() = CardPreview(NormSamples.aggressive())

@ProgressPreviews
@Composable
private fun NormProposalDiaryPreview() = CardPreview(NormSamples.down(eaten = 420), NormCardContext.DIARY)

@ProgressPreviews
@Composable
private fun NormQuietLinesPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            listOf(NormSamples.fewWeighIns, NormSamples.fewDays, NormSamples.nextCheck, NormSamples.fine).forEach {
                NormSuggestionCard(it, NormCardContext.PROGRESS, false, {}, {})
            }
        }
    }
}

@ProgressSheetPreviews
@Composable
private fun BelowFloorSheetPreview() {
    val s = (NormSamples.floorHold()).suggestion
    SheetPreviewFrame { BelowFloorContent(s, kcal = 1_420, onSafe = {}, onSet = {}) }
}

@ProgressSheetPreviews
@Composable
private fun NormDetailsSheetPreview() {
    SheetPreviewFrame { NormDetailsContent(NormSamples.down().suggestion, onClose = {}) }
}

@ProgressSheetPreviews
@Composable
private fun BelowFloorWithWarningsSheetPreview() {
    val base = NormSamples.floorHold().suggestion
    val option =
        checkNotNull(base.belowFloor).copy(
            kcal = 1_420,
            carbG = 0,
            warnings = listOf(PlanWarning.CarbsNegative(80), PlanWarning.RateTooAggressive(1.6, 1.0)),
        )
    SheetPreviewFrame { BelowFloorContent(base.copy(belowFloor = option), kcal = option.kcal, onSafe = {}, onSet = {}) }
}

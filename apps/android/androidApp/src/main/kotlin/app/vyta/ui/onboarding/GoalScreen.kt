@file:Suppress("TooManyFunctions")

package app.vyta.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.goal.samePace
import app.vyta.shared.presentation.onboarding.BmiNote
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.GoalHint
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.shared.presentation.onboarding.OnboardingUiState
import app.vyta.shared.presentation.onboarding.PaceNote
import app.vyta.shared.presentation.onboarding.StepBlock
import app.vyta.shared.presentation.onboarding.withPaceRows
import app.vyta.ui.auth.AuthFrame
import app.vyta.ui.auth.AuthHeader
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.settings.FloorLocked
import app.vyta.ui.settings.PaceRows
import app.vyta.ui.settings.allClamped
import app.vyta.ui.settings.floorLocked
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate

private const val TARGET_STEP = 0.5
private const val MIN_TARGET = 40.0
private const val MAX_TARGET = 200.0

@Composable
fun GoalScreen(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val block = state.goalBlock
    AuthFrame(
        onBack = { onEvent(OnboardingEvent.Back) },
        modifier = modifier,
        topBar = { StepTopBar(STEP_GOAL) { onEvent(OnboardingEvent.Back) } },
        bottomBar = {
            VytaPrimaryButton(
                text = goalCtaText(state),
                onClick = { onEvent(OnboardingEvent.Calculate) },
                enabled = block == null,
                disabledReason = block?.let { blockReason(it) },
                showReason = true,
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.GOAL_CALCULATE),
            )
        },
    ) {
        val maintain = state.goal == GoalChoice.MAINTAIN
        AuthHeader(
            title = stringResource(R.string.goal_title),
            subtitle = stringResource(if (maintain) R.string.goal_subtitle_hold else R.string.goal_subtitle_target),
        )
        GoalChoices(state, onEvent)
        if (maintain) {
            HoldNote()
        } else {
            TargetSection(state, onEvent)
            PaceSection(state, onEvent)
        }
        if (state.saveError != null) {
            Text(
                text = stringResource(R.string.goal_save_error),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.error,
                modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
            )
        }
    }
    state.floorDialog?.let { FloorDialogView(it, onEvent) }
}

@Composable
private fun blockReason(block: StepBlock): String =
    when (block) {
        StepBlock.TARGET_WRONG_SIDE -> stringResource(R.string.goal_wrong_side_reason)
        StepBlock.PACE_UNCONFIRMED -> stringResource(R.string.pace_acknowledge_reason)
        StepBlock.SEX_REQUIRED -> stringResource(R.string.sex_reason)
    }

@Composable
private fun GoalChoices(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    FormSection(stringResource(R.string.goal_group)) {
        ChoiceGroup { cell ->
            GoalChoice.entries.forEach { goal ->
                ChoiceCard(
                    title =
                        stringResource(
                            when (goal) {
                                GoalChoice.CUT -> R.string.goal_cut
                                GoalChoice.MAINTAIN -> R.string.goal_maintain
                                GoalChoice.GAIN -> R.string.goal_gain
                            },
                        ),
                    selected = state.goal == goal,
                    onClick = { onEvent(OnboardingEvent.GoalSelected(goal)) },
                    modifier = cell.testTag(OnboardingTags.goal(goal)),
                    // Three equal cells on a 360 dp phone: the 16 dp inset would break "Сбросить" mid-word.
                    horizontalPadding = VytaSpacing.Xs,
                )
            }
        }
    }
}

@Composable
private fun HoldNote() {
    // Inset like the headline above and the section labels: the board's text column starts 4 dp inside the cards.
    Column(
        modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            text = stringResource(R.string.hold_head),
            style = MaterialTheme.typography.titleMedium,
            color = VytaTheme.colors.ink,
        )
        Text(
            text = stringResource(R.string.hold_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
        )
    }
}

@Composable
private fun TargetSection(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    val target = state.targetWeightKg ?: return
    VytaStepper(
        label = stringResource(R.string.target_label),
        valueText = kgText(target),
        unit = stringResource(R.string.target_unit),
        decrementDescription = stringResource(R.string.target_decrement),
        incrementDescription = stringResource(R.string.target_increment),
        onDecrement = { onEvent(OnboardingEvent.TargetChanged(target - TARGET_STEP)) },
        onIncrement = { onEvent(OnboardingEvent.TargetChanged(target + TARGET_STEP)) },
        rangeInfo = ProgressBarRangeInfo(target.toFloat(), MIN_TARGET.toFloat()..MAX_TARGET.toFloat()),
        size = VytaStepperSize.Compact,
        showLabel = true,
        canDecrement = target > MIN_TARGET,
        canIncrement = target < MAX_TARGET,
        typing =
            VytaStepperTyping(
                MIN_TARGET,
                MAX_TARGET,
                { onEvent(OnboardingEvent.TargetChanged(it)) },
                stringResource(R.string.target_typing),
            ),
        modifier = Modifier.testTag(OnboardingTags.GOAL_TARGET),
    )
    Text(
        text = stringResource(R.string.target_typing_hint),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
    )
    GoalHintText(state)
}

@Composable
private fun GoalHintText(state: OnboardingUiState) {
    val colors = VytaTheme.colors
    val sign = if (state.goal == GoalChoice.CUT) "−" else "+"
    val (text, isError) =
        when (val hint = state.goalHint) {
            is GoalHint.WrongSide -> {
                stringResource(
                    if (hint.goal == GoalChoice.CUT) R.string.goal_wrong_side_cut else R.string.goal_wrong_side_gain,
                    kgText(hint.currentKg),
                ) to true
            }

            is GoalHint.NoRoomToCut -> {
                stringResource(R.string.goal_no_room_to_cut, kgText(hint.minTargetKg)) to true
            }

            is GoalHint.Estimate -> {
                estimateText(hint, sign, state) to false
            }

            null -> {
                return
            }
        }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) colors.error else colors.sec,
        modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
    )
}

@Composable
private fun estimateText(
    hint: GoalHint.Estimate,
    sign: String,
    state: OnboardingUiState,
): String {
    val pace = sign + paceText(state.effectivePace)
    val base =
        hint.date?.let {
            stringResource(
                R.string.goal_estimate,
                kgText(hint.diffKg),
                pace,
                goalDateText(it, hint.showYear),
            )
        }
            ?: stringResource(R.string.goal_estimate_no_date, kgText(hint.diffKg), pace)
    val bmi =
        when (hint.bmiNote) {
            BmiNote.TARGET_BELOW_RANGE -> stringResource(R.string.goal_bmi_below, state.heightCm)
            BmiNote.TARGET_ABOVE_RANGE -> stringResource(R.string.goal_bmi_above, state.heightCm)
            null -> null
        }
    return listOfNotNull(base, bmi).joinToString(" ")
}

@Composable
private fun goalCtaText(state: OnboardingUiState): String {
    val kcal =
        if (state.goal == GoalChoice.MAINTAIN) {
            state.maintainKcal
        } else {
            state.paceRows.firstOrNull { samePace(it.kgPerWeek, state.effectivePace) }?.kcal
        }
    return if (kcal != null) {
        stringResource(R.string.goal_cta, NumberFormat.integer(kcal))
    } else {
        stringResource(R.string.goal_calculate)
    }
}

@Composable
private fun PaceSection(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    val everyRowClamped = state.paceRows.allClamped()
    val locked = state.paceRows.floorLocked()
    FormSection(stringResource(R.string.pace_label)) {
        when {
            // Every pace ends in the same norm and date: nothing to choose, so one static line instead of the list.
            locked -> {
                FloorLocked(state.paceRows.first())
            }

            else -> {
                // Every row is raised to the floor: the note goes up here, once, instead of under the list.
                if (everyRowClamped) FloorNote(state)
                PaceRows(
                    goal = state.goal,
                    rows = state.paceRows,
                    selectedKgPerWeek = state.effectivePace,
                    onSelect = { onEvent(OnboardingEvent.PaceSelected(it)) },
                    tag = { OnboardingTags.pace(it) },
                )
            }
        }
    }
    if (!locked) {
        Text(
            text = stringResource(R.string.goal_dates_note),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
        )
        if (!everyRowClamped) FloorNote(state)
    }
    val note = state.paceNote ?: return
    PaceNoteView(note, state, onEvent)
}

@Composable
private fun FloorNote(state: OnboardingUiState) {
    val row = state.paceRows.firstOrNull { samePace(it.kgPerWeek, state.effectivePace) && it.clamped } ?: return
    val date = row.date
    Text(
        text =
            if (date != null) {
                stringResource(
                    R.string.edit_goal_note_floor,
                    NumberFormat.integer(row.kcal),
                    "−" + paceText(row.kgPerWeek),
                    goalDateText(date, row.dateShowYear),
                )
            } else {
                stringResource(R.string.edit_goal_note_floor_undated, NumberFormat.integer(row.kcal))
            },
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.ink,
        modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
    )
}

@Composable
private fun PaceNoteView(
    note: PaceNote,
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
) {
    if (note.aggressive) {
        Text(
            text = stringResource(R.string.edit_goal_note_fast_gain),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.ink,
            modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
        )
    }
    if (note.aggressive) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .toggleable(
                        value = state.paceAcknowledged,
                        role = Role.Checkbox,
                        onValueChange = { onEvent(OnboardingEvent.PaceAcknowledged(it)) },
                    ).testTag(OnboardingTags.PACE_ACK),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            Checkbox(checked = state.paceAcknowledged, onCheckedChange = null)
            Text(
                text = stringResource(R.string.pace_acknowledge),
                style = MaterialTheme.typography.bodyMedium,
                color = VytaTheme.colors.ink,
            )
        }
    }
}

private val previewToday = LocalDate(2026, 11, 29)
private val previewState =
    OnboardingUiState(sex = Sex.MALE, ageYears = 34, heightCm = 180, weightKg = 78.4, today = previewToday)

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun GoalCutPreview() {
    VytaTheme { GoalScreen(previewState.copy(targetOverrideKg = 72.0).withPaceRows(), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun GoalWrongSidePreview() {
    VytaTheme { GoalScreen(previewState.copy(targetOverrideKg = 80.0).withPaceRows(), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun GoalFastGainPreview() {
    VytaTheme { GoalScreen(previewState.copy(goal = GoalChoice.GAIN, paceKgPerWeek = 0.5).withPaceRows(), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun GoalHoldPreview() {
    VytaTheme { GoalScreen(previewState.copy(goal = GoalChoice.MAINTAIN).withPaceRows(), {}) }
}

/** A light older woman: the calorie floor lifts every pace to one norm and one date, so the list becomes a line. */
@Suppress("MagicNumber") // sample data of the previews
@VytaPreviews
@VytaPhonePreviews
@Composable
private fun GoalAllClampedPreview() {
    VytaTheme {
        GoalScreen(
            OnboardingUiState(
                sex = Sex.FEMALE,
                ageYears = 60,
                heightCm = 155,
                weightKg = 52.2,
                activity = ActivityLevel.SEDENTARY,
                targetOverrideKg = 48.0,
                today = previewToday,
            ).withPaceRows(),
            {},
        )
    }
}

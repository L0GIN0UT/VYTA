@file:Suppress("TooManyFunctions", "MatchingDeclarationName") // one small composable per block of the screen

package app.vyta.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.goal.AboutSummary
import app.vyta.shared.presentation.goal.EditGoalEffect
import app.vyta.shared.presentation.goal.EditGoalEvent
import app.vyta.shared.presentation.goal.EditGoalUiState
import app.vyta.shared.presentation.goal.EditGoalViewModel
import app.vyta.shared.presentation.goal.GoalNote
import app.vyta.shared.presentation.goal.PaceRowInput
import app.vyta.shared.presentation.goal.PaceRowPreview
import app.vyta.shared.presentation.goal.PaceRowPreviews
import app.vyta.shared.presentation.goal.TargetHint
import app.vyta.shared.presentation.goal.samePace
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.PaceTag
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.onboarding.ChoiceCard
import app.vyta.ui.onboarding.ChoiceGroup
import app.vyta.ui.onboarding.FormSection
import app.vyta.ui.onboarding.goalDateText
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.preview.VytaTallPreviews
import app.vyta.ui.profile.ResumedEffects
import app.vyta.ui.profile.formatDayMonth
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.profile.label
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.koin.compose.viewmodel.koinViewModel

object EditGoalTags {
    const val SCREEN = "edit_goal_screen"
    const val TARGET = "edit_goal_target"
    const val SAVE = "edit_goal_save"
    const val ABOUT = "edit_goal_about"
    const val FLOOR_LOCKED = "edit_goal_floor_locked"

    fun goal(goal: GoalChoice) = "edit_goal_${goal.name.lowercase()}"

    fun pace(kg: Double) = "edit_goal_pace_$kg"
}

private const val MIN_TARGET = 40.0
private const val MAX_TARGET = 200.0
private const val TARGET_STEP = 0.5

@Composable
fun EditGoalRoot(onBack: () -> Unit, onAbout: () -> Unit) {
    val viewModel = koinViewModel<EditGoalViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onBack)
    ResumedEffects(viewModel.effects) { if (it == EditGoalEffect.Close) close() }
    EditGoalScreen(state, viewModel::onEvent, onBack = onBack, onAbout = onAbout)
}

@Composable
@Suppress("CyclomaticComplexMethod") // one branch per block of the screen
fun EditGoalScreen(
    state: EditGoalUiState,
    onEvent: (EditGoalEvent) -> Unit,
    onBack: () -> Unit,
    onAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsFrame(
        title = stringResource(R.string.edit_goal_title),
        onBack = onBack,
        modifier = modifier,
        tag = EditGoalTags.SCREEN,
        bottom = {
            val kcal = state.kcal
            if (state.canSave && kcal != null) {
                VytaPrimaryButton(
                    text = stringResource(R.string.edit_goal_cta, NumberFormat.integer(kcal)),
                    onClick = { onEvent(EditGoalEvent.Save) },
                    modifier = Modifier.fillMaxWidth().testTag(EditGoalTags.SAVE),
                )
            } else {
                VytaPrimaryButton(
                    text =
                        stringResource(
                            if (state.hint is TargetHint.WrongSide) {
                                R.string.settings_save
                            } else {
                                R.string.settings_no_change
                            },
                        ),
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().testTag(EditGoalTags.SAVE),
                )
            }
        },
    ) {
        if (state.missing) {
            Caption(stringResource(R.string.settings_nothing_to_edit))
            return@SettingsFrame
        }
        GoalChoices(state, onEvent)
        if (state.goal != GoalChoice.MAINTAIN) {
            TargetBlock(state, onEvent)
            if (state.rows.isNotEmpty()) {
                FormSection(stringResource(R.string.edit_goal_pace_label)) {
                    val floor = state.note as? GoalNote.FloorRaised
                    when {
                        // Every pace ends in the same norm and date: choosing is meaningless, so say it once.
                        state.rows.floorLocked() -> {
                            FloorLocked(state.rows.first())
                        }

                        // Every row is raised to the floor: one note up here says it once instead of on every row.
                        else -> {
                            if (floor != null && state.floorOnTop()) NoteText(floor)
                            PaceRows(
                                state.goal,
                                state.rows,
                                state.paceKgPerWeek,
                                { onEvent(EditGoalEvent.PaceSelected(it)) },
                            ) { EditGoalTags.pace(it) }
                        }
                    }
                }
                if (!state.rows.floorLocked()) Caption(stringResource(R.string.edit_goal_dates_note))
            }
        }
        state.note?.takeUnless { it is GoalNote.FloorRaised && state.floorOnTop() }?.let { NoteText(it) }
        if (state.error != null) {
            Text(
                text = stringResource(R.string.settings_save_failed),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.error,
            )
        }
        state.about?.let { AboutLink(it, onAbout) }
    }
}

private fun EditGoalUiState.floorOnTop(): Boolean = goal != GoalChoice.MAINTAIN && rows.allClamped()

@Composable
private fun GoalChoices(state: EditGoalUiState, onEvent: (EditGoalEvent) -> Unit) {
    FormSection(stringResource(R.string.edit_goal_goal_label)) {
        ChoiceGroup { cell ->
            GoalChoice.entries.forEach { goal ->
                ChoiceCard(
                    title =
                        stringResource(
                            when (goal) {
                                GoalChoice.CUT -> R.string.profile_goal_name_cut
                                GoalChoice.MAINTAIN -> R.string.profile_goal_name_maintain
                                GoalChoice.GAIN -> R.string.profile_goal_name_gain
                            },
                        ),
                    selected = state.goal == goal,
                    onClick = { onEvent(EditGoalEvent.GoalSelected(goal)) },
                    modifier = cell.testTag(EditGoalTags.goal(goal)),
                    horizontalPadding = VytaSpacing.Xs,
                )
            }
        }
    }
}

@Composable
private fun TargetBlock(state: EditGoalUiState, onEvent: (EditGoalEvent) -> Unit) {
    val target = state.targetKg ?: return
    VytaStepper(
        label = stringResource(R.string.edit_goal_target_label),
        valueText = NumberFormat.decimal(target, 1),
        unit = stringResource(R.string.edit_goal_target_unit),
        decrementDescription = stringResource(R.string.edit_goal_target_less),
        incrementDescription = stringResource(R.string.edit_goal_target_more),
        onDecrement = { onEvent(EditGoalEvent.TargetChanged(target - TARGET_STEP)) },
        onIncrement = { onEvent(EditGoalEvent.TargetChanged(target + TARGET_STEP)) },
        rangeInfo = ProgressBarRangeInfo(target.toFloat(), MIN_TARGET.toFloat()..MAX_TARGET.toFloat()),
        size = VytaStepperSize.Compact,
        showLabel = true,
        canDecrement = target > MIN_TARGET,
        canIncrement = target < MAX_TARGET,
        typing =
            VytaStepperTyping(
                MIN_TARGET,
                MAX_TARGET,
                { onEvent(EditGoalEvent.TargetChanged(it)) },
                stringResource(R.string.target_typing),
            ),
        modifier = Modifier.testTag(EditGoalTags.TARGET),
    )
    val colors = VytaTheme.colors
    when (val hint = state.hint) {
        is TargetHint.WrongSide -> {
            Text(
                text =
                    stringResource(
                        if (hint.goal == GoalChoice.CUT) {
                            R.string.edit_goal_hint_wrong_cut
                        } else {
                            R.string.edit_goal_hint_wrong_gain
                        },
                        formatWeight(hint.currentKg),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }

        is TargetHint.Estimate -> {
            val day = hint.weighedOn
            Caption(
                if (day != null) {
                    stringResource(
                        R.string.edit_goal_hint_estimate,
                        formatWeight(hint.currentKg),
                        formatDayMonth(day, withYear = false),
                        formatWeight(hint.diffKg),
                    )
                } else {
                    stringResource(
                        R.string.edit_goal_hint_estimate_undated,
                        formatWeight(hint.currentKg),
                        formatWeight(hint.diffKg),
                    )
                },
            )
        }

        null -> {
            Unit
        }
    }
}

@Composable
private fun NoteText(note: GoalNote) {
    val text =
        when (note) {
            is GoalNote.FloorRaised -> floorNote(note)
            GoalNote.FastGain -> stringResource(R.string.edit_goal_note_fast_gain)
            is GoalNote.Hold -> stringResource(R.string.edit_goal_note_hold, NumberFormat.integer(note.kcal))
        }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.ink,
        modifier = Modifier.fillMaxWidth().padding(vertical = VytaSpacing.Xs),
    )
}

@Composable
private fun floorNote(note: GoalNote.FloorRaised): String {
    val kcal = NumberFormat.integer(note.floorKcal)
    val date = note.date
    return if (date != null) {
        stringResource(
            R.string.edit_goal_note_floor,
            kcal,
            paceSigned(note.paceKgPerWeek, minus = true),
            goalDateText(date, note.dateShowYear),
        )
    } else {
        stringResource(R.string.edit_goal_note_floor_undated, kcal)
    }
}

@Composable
private fun AboutLink(about: AboutSummary, onAbout: () -> Unit) {
    SurfaceCard {
        NavRow(
            title = stringResource(R.string.edit_goal_about_title),
            hint =
                stringResource(
                    R.string.edit_goal_about_hint,
                    about.ageYears,
                    about.heightCm,
                    stringResource(about.activity.nameRes()),
                ),
            onClick = onAbout,
            modifier = Modifier.testTag(EditGoalTags.ABOUT),
        )
    }
}

internal fun ActivityLevel.nameRes(): Int =
    when (this) {
        ActivityLevel.SEDENTARY -> R.string.activity_name_sedentary
        ActivityLevel.LIGHT -> R.string.activity_name_light
        ActivityLevel.MODERATE -> R.string.activity_name_moderate
        ActivityLevel.HIGH -> R.string.activity_name_high
        ActivityLevel.VERY_HIGH -> R.string.activity_name_very_high
    }

/** One pace option per card: "−0,5 · обычно", then what choosing it means: "2 150 ккал · к 27 февраля". */
@Composable
internal fun PaceRows(
    goal: GoalChoice,
    rows: List<PaceRowPreview>,
    selectedKgPerWeek: Double,
    onSelect: (Double) -> Unit,
    tag: (Double) -> String,
) {
    // When every row says "минимум", the line is noise: the section's note says it once.
    val everyRowClamped = rows.allClamped()
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        rows.forEach { row ->
            OptionCard(
                selected = samePace(row.kgPerWeek, selectedKgPerWeek),
                onSelect = { onSelect(row.kgPerWeek) },
                modifier = Modifier.testTag(tag(row.kgPerWeek)),
            ) {
                val name =
                    if (row.current) {
                        stringResource(
                            R.string.edit_goal_pace_current,
                        )
                    } else {
                        stringResource(row.tag.label())
                    }
                Text(
                    text = paceSigned(row.kgPerWeek, goal == GoalChoice.CUT) + " · " + name,
                    style = MaterialTheme.typography.titleSmall,
                    color = VytaTheme.colors.ink,
                )
                Text(text = kcalDateLine(row), style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
                if (row.clamped && !everyRowClamped) {
                    Text(
                        text = stringResource(R.string.edit_goal_pace_minimum),
                        style = MaterialTheme.typography.bodySmall,
                        color = VytaTheme.colors.sec,
                    )
                }
            }
        }
    }
}

/** True when the calorie floor raised the norm of every offered pace. */
internal fun List<PaceRowPreview>.allClamped(): Boolean = isNotEmpty() && all { it.clamped }

/** Every pace is raised to the floor AND leads to the same norm and date: there is nothing left to choose. */
internal fun List<PaceRowPreview>.floorLocked(): Boolean =
    allClamped() && map { it.kcal to it.date }.distinct().size == 1

/** The static replacement of the pace list when [floorLocked]: the status line and why the norm is not lower. */
@Composable
internal fun FloorLocked(row: PaceRowPreview) {
    val kcal = NumberFormat.integer(row.kcal)
    val date = row.date?.let { goalDateText(it, row.dateShowYear) }
    SurfaceCard(modifier = Modifier.testTag(EditGoalTags.FLOOR_LOCKED)) {
        Column(modifier = Modifier.padding(VytaSpacing.L), verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Text(
                text =
                    if (date != null) {
                        stringResource(R.string.edit_goal_floor_locked, kcal, date)
                    } else {
                        stringResource(R.string.edit_goal_floor_locked_undated, kcal)
                    },
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
            Caption(
                if (date != null) {
                    stringResource(R.string.edit_goal_note_floor_locked, kcal, date)
                } else {
                    stringResource(R.string.edit_goal_note_floor_locked_undated, kcal)
                },
            )
        }
    }
}

@Composable
private fun kcalDateLine(row: PaceRowPreview): String {
    val kcal = NumberFormat.integer(row.kcal)
    val date = row.date ?: return stringResource(R.string.edit_goal_pace_kcal, kcal)
    return stringResource(R.string.edit_goal_pace_kcal_date, kcal, goalDateText(date, row.dateShowYear))
}

private fun paceSigned(kg: Double, minus: Boolean): String =
    (if (minus) "−" else "+") + NumberFormat.decimal(kg, 2).trimEnd('0').trimEnd(',')

private val previewRows =
    listOf(
        PaceRowPreview(0.25, PaceTag.SOFT, 2430, LocalDate(2027, 5, 9), false, clamped = false, current = false),
        PaceRowPreview(0.5, PaceTag.USUAL, 2150, LocalDate(2027, 2, 28), false, clamped = false, current = true),
        PaceRowPreview(0.75, PaceTag.FAST, 1880, LocalDate(2027, 1, 24), false, clamped = false, current = false),
    )

@Suppress("MagicNumber") // sample data of the previews
@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun EditGoalPreview() {
    VytaTheme {
        EditGoalScreen(
            EditGoalUiState(
                loading = false,
                goal = GoalChoice.CUT,
                paceKgPerWeek = 0.5,
                targetKg = 72.0,
                weightKg = 78.4,
                rows = previewRows,
                hint = TargetHint.Estimate(78.4, LocalDate(2026, 11, 29), 6.4),
                kcal = 1880,
                changed = true,
                about = AboutSummary(34, 180, ActivityLevel.MODERATE),
            ).copy(paceKgPerWeek = 0.75),
            onEvent = {},
            onBack = {},
            onAbout = {},
        )
    }
}

/**
 * A small, light woman: the calorie floor lifts every pace, so all rows are "minimum". Built with the real calculator
 * (the same one the view model uses), so the norm, the hint and the dates agree with each other.
 */
@Suppress("MagicNumber") // sample data of the previews
private fun floorPreviewState(): EditGoalUiState {
    val today = LocalDate(2026, 11, 29)
    val input =
        PaceRowInput(
            sex = Sex.FEMALE,
            ageYears = 60,
            heightCm = 155.0,
            weightKg = 52.2,
            activity = ActivityLevel.SEDENTARY,
            macros = MacroSettings(),
            goal = GoalChoice.CUT,
            targetKg = 48.0,
            currentPaceKgPerWeek = 0.25,
            today = today,
        )
    val rows = PaceRowPreviews.of(input)
    val selected = rows.last()
    return EditGoalUiState(
        loading = false,
        goal = GoalChoice.CUT,
        paceKgPerWeek = selected.kgPerWeek,
        targetKg = input.targetKg,
        weightKg = input.weightKg,
        rows = rows,
        hint = TargetHint.Estimate(input.weightKg, today, 4.2),
        note = GoalNote.FloorRaised(selected.kcal, selected.kgPerWeek, selected.date, selected.dateShowYear),
        kcal = selected.kcal,
        changed = true,
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun EditGoalFloorPreview() {
    VytaTheme { EditGoalScreen(floorPreviewState(), onEvent = {}, onBack = {}, onAbout = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun EditGoalHoldPreview() {
    VytaTheme {
        EditGoalScreen(
            EditGoalUiState(
                loading = false,
                goal = GoalChoice.MAINTAIN,
                weightKg = 78.4,
                note = GoalNote.Hold(2700),
                kcal = 2700,
                changed = true,
            ),
            onEvent = {},
            onBack = {},
            onAbout = {},
        )
    }
}

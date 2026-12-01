@file:Suppress("MatchingDeclarationName") // the screen's test tags sit beside it

package app.vyta.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.goal.EditAboutEffect
import app.vyta.shared.presentation.goal.EditAboutEvent
import app.vyta.shared.presentation.goal.EditAboutUiState
import app.vyta.shared.presentation.goal.EditAboutViewModel
import app.vyta.ui.components.ProvideFormStacking
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.onboarding.ChoiceCard
import app.vyta.ui.onboarding.ChoiceGroup
import app.vyta.ui.onboarding.FormSection
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.preview.VytaTallPreviews
import app.vyta.ui.profile.ResumedEffects
import app.vyta.ui.profile.formatDayMonth
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.koin.compose.viewmodel.koinViewModel

private val WEIGHT_VALUE_SIZE = 32.sp

object EditAboutTags {
    const val SCREEN = "edit_about_screen"
    const val SAVE = "edit_about_save"
    const val AGE = "edit_about_age"
    const val HEIGHT = "edit_about_height"
    const val WEIGHT = "edit_about_weight"
    const val WEIGHT_VALUE = "edit_about_weight_value"
    const val WEIGHT_LINK = "edit_about_weight_link"

    fun sex(sex: Sex) = "edit_about_${sex.name.lowercase()}"

    fun activity(level: ActivityLevel) = "edit_about_activity_${level.name.lowercase()}"
}

@Composable
fun EditAboutRoot(onBack: () -> Unit, onOpenProgress: () -> Unit) {
    val viewModel = koinViewModel<EditAboutViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onBack)
    ResumedEffects(viewModel.effects) { if (it == EditAboutEffect.Close) close() }
    EditAboutScreen(state, viewModel::onEvent, onBack, onOpenProgress)
}

@Composable
fun EditAboutScreen(
    state: EditAboutUiState,
    onEvent: (EditAboutEvent) -> Unit,
    onBack: () -> Unit,
    onOpenProgress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsFrame(
        title = stringResource(R.string.edit_about_title),
        onBack = onBack,
        modifier = modifier,
        tag = EditAboutTags.SCREEN,
        bottom = {
            val after = state.normAfter
            if (state.changed && after != null && state.normBefore != after) {
                Text(
                    text =
                        stringResource(
                            R.string.edit_about_effect,
                            NumberFormat.integer(state.normBefore ?: after),
                            NumberFormat.integer(after),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            VytaPrimaryButton(
                text =
                    if (state.changed && after != null) {
                        stringResource(R.string.edit_about_cta, NumberFormat.integer(after))
                    } else {
                        stringResource(R.string.settings_no_change)
                    },
                onClick = { onEvent(EditAboutEvent.Save) },
                enabled = state.changed && !state.saving,
                modifier = Modifier.fillMaxWidth().testTag(EditAboutTags.SAVE),
            )
        },
    ) {
        if (state.missing) {
            Caption(stringResource(R.string.settings_nothing_to_edit))
            return@SettingsFrame
        }
        Caption(stringResource(R.string.edit_about_subtitle))
        FormSection(stringResource(R.string.edit_about_sex), inset = VytaSpacing.L) {
            ChoiceGroup(
                titles = listOf(stringResource(R.string.sex_male), stringResource(R.string.sex_female)),
            ) { cell ->
                Sex.entries.forEach { sex ->
                    ChoiceCard(
                        title = stringResource(if (sex == Sex.MALE) R.string.sex_male else R.string.sex_female),
                        selected = state.sex == sex,
                        onClick = { onEvent(EditAboutEvent.SexSelected(sex)) },
                        modifier = cell.testTag(EditAboutTags.sex(sex)),
                    )
                }
            }
        }
        ProvideFormStacking(
            listOf(
                stringResource(R.string.edit_about_age),
                stringResource(R.string.edit_about_height),
            ),
        ) {
            BodyStepper(
                label = stringResource(R.string.edit_about_age),
                value = state.ageYears,
                unit = stringResource(R.string.edit_about_age_unit),
                range = EditAboutUiState.MIN_AGE.toDouble()..EditAboutUiState.MAX_AGE.toDouble(),
                less = stringResource(R.string.edit_about_age_less),
                more = stringResource(R.string.edit_about_age_more),
                onChange = { onEvent(EditAboutEvent.AgeChanged(it)) },
                tag = EditAboutTags.AGE,
            )
            BodyStepper(
                label = stringResource(R.string.edit_about_height),
                value = state.heightCm,
                unit = stringResource(R.string.edit_about_height_unit),
                range = BodyProfile.MIN_HEIGHT_CM..BodyProfile.MAX_HEIGHT_CM,
                less = stringResource(R.string.edit_about_height_less),
                more = stringResource(R.string.edit_about_height_more),
                onChange = { onEvent(EditAboutEvent.HeightChanged(it)) },
                tag = EditAboutTags.HEIGHT,
            )
        }
        WeightRow(state, onOpenProgress)
        FormSection(stringResource(R.string.edit_about_activity), inset = VytaSpacing.L) {
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                ActivityLevel.entries.forEach { level ->
                    OptionCard(
                        selected = state.activity == level,
                        onSelect = { onEvent(EditAboutEvent.ActivitySelected(level)) },
                        modifier = Modifier.testTag(EditAboutTags.activity(level)),
                    ) {
                        Text(
                            text = stringResource(level.titleRes()),
                            style = MaterialTheme.typography.titleSmall,
                            color = VytaTheme.colors.ink,
                        )
                        Caption(stringResource(level.hintRes()))
                    }
                }
            }
        }
    }
}

@Composable
private fun BodyStepper(
    label: String,
    value: Int,
    unit: String,
    range: ClosedFloatingPointRange<Double>,
    less: String,
    more: String,
    onChange: (Int) -> Unit,
    tag: String,
) {
    VytaStepper(
        label = label,
        valueText = value.toString(),
        unit = unit,
        decrementDescription = less,
        incrementDescription = more,
        onDecrement = { onChange(value - 1) },
        onIncrement = { onChange(value + 1) },
        rangeInfo = ProgressBarRangeInfo(value.toFloat(), range.start.toFloat()..range.endInclusive.toFloat()),
        size = VytaStepperSize.Compact,
        showLabel = true,
        canDecrement = value > range.start,
        canIncrement = value < range.endInclusive,
        typing = VytaStepperTyping(range.start, range.endInclusive, { onChange(it.toInt()) }, label),
        modifier = Modifier.testTag(tag),
    )
}

/**
 * The stored weight is shown, not edited: weighing happens in Progress, so there is one place for it. Laid out like
 * the steppers above (label on the left, the figure right-aligned and large), with a real 48 dp link to Progress.
 */
@Composable
private fun WeightRow(state: EditAboutUiState, onOpenProgress: () -> Unit) {
    val colors = VytaTheme.colors
    val day = state.weightRecordedOn?.let { formatDayMonth(it, withYear = false) }
    SurfaceCard(modifier = Modifier.testTag(EditAboutTags.WEIGHT)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.edit_about_weight),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink,
                )
                if (day != null) Caption(stringResource(R.string.edit_about_weight_from, day))
            }
            VytaNumberText(
                value = formatWeight(state.weightKg),
                unit = stringResource(R.string.weight_unit),
                // The figure of the steppers above: 32 sp / 800.
                style =
                    MaterialTheme.typography.displaySmall.copy(
                        fontSize = WEIGHT_VALUE_SIZE,
                        fontWeight = FontWeight.ExtraBold,
                    ),
                modifier = Modifier.testTag(EditAboutTags.WEIGHT_VALUE),
            )
        }
        // Progress is a tab of its own: leaving with unsaved edits would drop them (the form is not kept), so the link
        // is only live while the form is clean; with edits it says when it will work instead.
        val clean = !state.changed
        Text(
            text =
                stringResource(
                    if (clean) R.string.edit_about_weight_link else R.string.edit_about_weight_link_dirty,
                ),
            // Only the live link looks like one; the "after saving" note is a quiet caption, not a big grey button.
            style = if (clean) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall,
            color = if (clean) colors.accentText else colors.sec,
            modifier =
                Modifier
                    // Air under the line: a wrapped note must not touch the card's bottom edge.
                    .padding(bottom = VytaSpacing.S)
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .let { if (clean) it.clickable(role = Role.Button, onClick = onOpenProgress) else it }
                    .wrapContentHeight(Alignment.CenterVertically)
                    .padding(horizontal = VytaSpacing.L)
                    .testTag(EditAboutTags.WEIGHT_LINK),
        )
    }
}

private fun ActivityLevel.titleRes(): Int =
    when (this) {
        ActivityLevel.SEDENTARY -> R.string.activity_sedentary
        ActivityLevel.LIGHT -> R.string.activity_light
        ActivityLevel.MODERATE -> R.string.activity_moderate
        ActivityLevel.HIGH -> R.string.activity_high
        ActivityLevel.VERY_HIGH -> R.string.activity_very_high
    }

private fun ActivityLevel.hintRes(): Int =
    when (this) {
        ActivityLevel.SEDENTARY -> R.string.activity_sedentary_hint
        ActivityLevel.LIGHT -> R.string.activity_light_hint
        ActivityLevel.MODERATE -> R.string.activity_moderate_hint
        ActivityLevel.HIGH -> R.string.activity_high_hint
        ActivityLevel.VERY_HIGH -> R.string.activity_very_high_hint
    }

@Suppress("MagicNumber") // sample data of the previews
@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun EditAboutPreview() {
    VytaTheme {
        EditAboutScreen(
            EditAboutUiState(
                loading = false,
                sex = Sex.MALE,
                ageYears = 34,
                heightCm = 182,
                activity = ActivityLevel.MODERATE,
                weightKg = 78.4,
                weightRecordedOn = LocalDate(2026, 11, 29),
                normBefore = 2150,
                normAfter = 2170,
                changed = true,
            ),
            onEvent = {},
            onBack = {},
            onOpenProgress = {},
        )
    }
}

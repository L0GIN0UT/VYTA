package app.vyta.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.vyta.R
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.shared.presentation.onboarding.OnboardingUiState
import app.vyta.ui.auth.AuthFrame
import app.vyta.ui.auth.AuthHeader
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepProgress
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private const val STEPS = 3
internal const val STEP_ABOUT = 1
internal const val STEP_ACTIVITY = 2
internal const val STEP_GOAL = 3
private const val WEIGHT_STEP = 0.1

@Composable
internal fun StepTopBar(step: Int, onBack: (() -> Unit)?) {
    VytaTopBar(
        onBack = onBack,
        progress = VytaStepProgress(step, STEPS, stringResource(R.string.onboarding_step_description, step, STEPS)),
        actions = {
            Text(
                text = stringResource(R.string.onboarding_step_label, step, STEPS),
                style = MaterialTheme.typography.labelMedium,
                color = VytaTheme.colors.sec,
                // The progress bar already speaks the step; the printed "1 из 3" would repeat it.
                modifier = Modifier.padding(end = VytaSpacing.L).clearAndSetSemantics {},
            )
        },
    )
}

@Composable
fun AboutScreen(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val block = state.aboutBlock
    AuthFrame(
        onBack = null,
        modifier = modifier,
        topBar = { StepTopBar(STEP_ABOUT, if (state.editing) ({ onEvent(OnboardingEvent.Back) }) else null) },
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.onboarding_next),
                onClick = { onEvent(OnboardingEvent.AboutNext) },
                enabled = block == null,
                disabledReason = block?.let { stringResource(R.string.sex_reason) },
                showReason = true,
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.ABOUT_NEXT),
            )
        },
    ) {
        AuthHeader(title = stringResource(R.string.about_title), subtitle = stringResource(R.string.about_subtitle))
        FormSection(stringResource(R.string.sex_label)) {
            ChoiceGroup { cell ->
                ChoiceCard(
                    title = stringResource(R.string.sex_male),
                    selected = state.sex == Sex.MALE,
                    onClick = { onEvent(OnboardingEvent.SexSelected(Sex.MALE)) },
                    modifier = cell.testTag(OnboardingTags.SEX_MALE),
                )
                ChoiceCard(
                    title = stringResource(R.string.sex_female),
                    selected = state.sex == Sex.FEMALE,
                    onClick = { onEvent(OnboardingEvent.SexSelected(Sex.FEMALE)) },
                    modifier = cell.testTag(OnboardingTags.SEX_FEMALE),
                )
            }
            if (state.sex == null) {
                Text(
                    text = stringResource(R.string.sex_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
                )
            }
        }
        VytaStepper(
            label = stringResource(R.string.age_label),
            valueText = state.ageYears.toString(),
            unit = stringResource(R.string.age_unit),
            decrementDescription = stringResource(R.string.age_decrement),
            incrementDescription = stringResource(R.string.age_increment),
            onDecrement = { onEvent(OnboardingEvent.AgeChanged(state.ageYears - 1)) },
            onIncrement = { onEvent(OnboardingEvent.AgeChanged(state.ageYears + 1)) },
            rangeInfo =
                ProgressBarRangeInfo(
                    state.ageYears.toFloat(),
                    OnboardingUiState.MIN_AGE.toFloat()..OnboardingUiState.MAX_AGE.toFloat(),
                ),
            size = VytaStepperSize.Compact,
            showLabel = true,
            canDecrement = state.ageYears > OnboardingUiState.MIN_AGE,
            canIncrement = state.ageYears < OnboardingUiState.MAX_AGE,
            typing =
                VytaStepperTyping(
                    OnboardingUiState.MIN_AGE.toDouble(),
                    OnboardingUiState.MAX_AGE.toDouble(),
                    { onEvent(OnboardingEvent.AgeChanged(it.toInt())) },
                    stringResource(R.string.age_typing),
                ),
            modifier = Modifier.testTag(OnboardingTags.AGE),
        )
        VytaStepper(
            label = stringResource(R.string.height_label),
            valueText = state.heightCm.toString(),
            unit = stringResource(R.string.height_unit),
            decrementDescription = stringResource(R.string.height_decrement),
            incrementDescription = stringResource(R.string.height_increment),
            onDecrement = { onEvent(OnboardingEvent.HeightChanged(state.heightCm - 1)) },
            onIncrement = { onEvent(OnboardingEvent.HeightChanged(state.heightCm + 1)) },
            rangeInfo =
                ProgressBarRangeInfo(
                    state.heightCm.toFloat(),
                    BodyProfile.MIN_HEIGHT_CM.toFloat()..BodyProfile.MAX_HEIGHT_CM.toFloat(),
                ),
            size = VytaStepperSize.Compact,
            showLabel = true,
            canDecrement = state.heightCm > BodyProfile.MIN_HEIGHT_CM,
            canIncrement = state.heightCm < BodyProfile.MAX_HEIGHT_CM,
            typing =
                VytaStepperTyping(
                    BodyProfile.MIN_HEIGHT_CM,
                    BodyProfile.MAX_HEIGHT_CM,
                    { onEvent(OnboardingEvent.HeightChanged(it.toInt())) },
                    stringResource(R.string.height_typing),
                ),
        )
        VytaStepper(
            label = stringResource(R.string.weight_label),
            valueText = kgText(state.weightKg),
            unit = stringResource(R.string.weight_unit),
            decrementDescription = stringResource(R.string.weight_decrement),
            incrementDescription = stringResource(R.string.weight_increment),
            onDecrement = { onEvent(OnboardingEvent.WeightChanged(state.weightKg - WEIGHT_STEP)) },
            onIncrement = { onEvent(OnboardingEvent.WeightChanged(state.weightKg + WEIGHT_STEP)) },
            rangeInfo =
                ProgressBarRangeInfo(
                    state.weightKg.toFloat(),
                    BodyProfile.MIN_WEIGHT_KG.toFloat()..BodyProfile.MAX_WEIGHT_KG.toFloat(),
                ),
            size = VytaStepperSize.Compact,
            showLabel = true,
            canDecrement = state.weightKg > BodyProfile.MIN_WEIGHT_KG,
            canIncrement = state.weightKg < BodyProfile.MAX_WEIGHT_KG,
            typing =
                VytaStepperTyping(
                    BodyProfile.MIN_WEIGHT_KG,
                    BodyProfile.MAX_WEIGHT_KG,
                    { onEvent(OnboardingEvent.WeightChanged(it)) },
                    stringResource(R.string.weight_typing),
                ),
        )
        Text(
            text = stringResource(R.string.about_typing_hint) + " " + stringResource(R.string.about_weight_hint),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(horizontal = VytaSpacing.Xs),
        )
        // In the scrolling content, not in the dock: the dock stays one button, and the note is read with the form.
        Text(
            text = stringResource(R.string.about_adults_only),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(horizontal = VytaSpacing.Xs).testTag(OnboardingTags.ABOUT_ADULTS_ONLY),
        )
    }
}

@Composable
fun Under18Screen(onEvent: (OnboardingEvent) -> Unit, modifier: Modifier = Modifier) {
    AuthFrame(
        onBack = { onEvent(OnboardingEvent.Back) },
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.under18_change_age),
                onClick = { onEvent(OnboardingEvent.Back) },
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.UNDER18_CHANGE_AGE),
            )
            VytaTextButton(
                text = stringResource(R.string.under18_to_start),
                onClick = { onEvent(OnboardingEvent.ToStart) },
                modifier = Modifier.testTag(OnboardingTags.UNDER18_TO_START),
            )
        },
    ) {
        AuthHeader(
            title = stringResource(R.string.under18_title),
            subtitle = stringResource(R.string.under18_body),
            icon = R.drawable.ic_ph_info,
        )
        VytaBanner(
            title = stringResource(R.string.under18_mistake_title),
            text = stringResource(R.string.under18_mistake_body),
            icon = R.drawable.ic_ph_info,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun ActivityScreen(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    AuthFrame(
        onBack = { onEvent(OnboardingEvent.Back) },
        modifier = modifier,
        topBar = { StepTopBar(STEP_ACTIVITY) { onEvent(OnboardingEvent.Back) } },
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.onboarding_next),
                onClick = { onEvent(OnboardingEvent.ActivityNext) },
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.ACTIVITY_NEXT),
            )
        },
    ) {
        AuthHeader(
            title = stringResource(R.string.activity_title),
            subtitle = stringResource(R.string.activity_subtitle),
        )
        FormSection(stringResource(R.string.activity_group)) {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                ActivityLevel.entries.forEach { level ->
                    ChoiceCard(
                        title = activityName(level),
                        description = activityHint(level),
                        selected = state.activity == level,
                        onClick = { onEvent(OnboardingEvent.ActivitySelected(level)) },
                        modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.activity(level)),
                    )
                }
            }
        }
    }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun AboutPreview() {
    VytaTheme { AboutScreen(OnboardingUiState(), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun AboutFilledPreview() {
    VytaTheme { AboutScreen(OnboardingUiState(sex = Sex.FEMALE, ageYears = 34, heightCm = 180, weightKg = 78.4), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun Under18Preview() {
    VytaTheme { Under18Screen({}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun ActivityPreview() {
    VytaTheme { ActivityScreen(OnboardingUiState(activity = ActivityLevel.MODERATE), {}) }
}

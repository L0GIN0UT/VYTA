package app.vyta.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.profile.PlanSummary
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

// --- Goal -------------------------------------------------------------------------------------------------------

@Composable
internal fun PlanCard(plan: PlanSummary, onEdit: () -> Unit) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .padding(horizontal = VytaSpacing.Screen)
                .padding(top = VytaSpacing.S)
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(colors.surf)
                .padding(VytaSpacing.L)
                .testTag(ProfileTags.PLAN_CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        GoalHeader(plan, onEdit)
        WeightBlock(plan)
        HorizontalDivider(color = colors.emptyLine)
        NormAndWeight(plan)
        Labeled(stringResource(R.string.profile_macros_label)) {
            VytaNumberText(
                value = stringResource(R.string.profile_macros_value, plan.proteinG, plan.fatG, plan.carbG),
                unit = stringResource(R.string.profile_macros_unit),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalHeader(plan: PlanSummary, onEdit: () -> Unit) {
    val colors = VytaTheme.colors
    // Stacks at large fonts: the button never squeezes the title into one-letter lines.
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Column(modifier = Modifier.weight(1f, fill = true)) {
            Text(
                text = stringResource(R.string.profile_goal_label),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            Text(text = goalTitle(plan), style = MaterialTheme.typography.titleLarge, color = colors.ink)
        }
        Text(
            text = stringResource(R.string.profile_goal_edit),
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink,
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Button)
                    .background(colors.accentSoft)
                    .clickable(role = Role.Button, onClick = onEdit)
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                    .testTag(ProfileTags.EDIT_GOAL),
        )
    }
}

@Composable
private fun WeightBlock(plan: PlanSummary) {
    val weight = plan.weightKg ?: return
    val target = plan.targetWeightKg
    val date = plan.expectedGoalDate
    if (target == null) return
    Labeled(stringResource(R.string.profile_weight_goal_label)) {
        VytaNumberText(
            value = stringResource(R.string.profile_weight_goal_value, formatWeight(weight), formatWeight(target)),
            unit =
                if (date != null) {
                    stringResource(
                        R.string.profile_weight_goal_unit,
                        formatDayMonth(date, plan.goalDateNeedsYear),
                    )
                } else {
                    stringResource(R.string.profile_weight_unit_kg)
                },
            style = MaterialTheme.typography.headlineMedium,
        )
        if (date != null) {
            Text(
                text = stringResource(R.string.profile_goal_note),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

@Composable
private fun NormAndWeight(plan: PlanSummary) {
    Labeled(stringResource(R.string.profile_norm_label)) {
        VytaNumberText(
            value = NumberFormat.integer(plan.kcalTarget),
            unit = stringResource(R.string.profile_norm_unit),
        )
    }
}

/** Shown instead of the goal card when no plan exists: one clear way to get one. */
@Composable
internal fun NoPlanCard(onCalculate: () -> Unit) {
    Column(
        modifier =
            Modifier
                .padding(horizontal = VytaSpacing.Screen)
                .padding(top = VytaSpacing.S)
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(VytaTheme.colors.surf)
                .padding(VytaSpacing.L)
                .testTag(ProfileTags.NO_PLAN_CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            text = stringResource(R.string.profile_no_plan_title),
            style = MaterialTheme.typography.titleLarge,
            color = VytaTheme.colors.ink,
        )
        VytaPrimaryButton(
            text = stringResource(R.string.profile_no_plan_action),
            onClick = onCalculate,
            modifier = Modifier.fillMaxWidth().testTag(ProfileTags.EDIT_GOAL),
        )
    }
}

@Composable
private fun Labeled(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
        content()
    }
}

@file:Suppress("TooManyFunctions") // one small composable per card of the profile

package app.vyta.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.GoalType
import app.vyta.shared.presentation.onboarding.PaceTag
import app.vyta.shared.presentation.profile.PlanSummary
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.presentation.profile.SyncSectionState
import app.vyta.shared.settings.ThemeMode
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.progress.shortDate
import app.vyta.ui.progress.spokenKg
import app.vyta.ui.settings.GroupLabel
import app.vyta.ui.settings.NavRow
import app.vyta.ui.settings.SurfaceCard
import app.vyta.ui.settings.litresText
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlin.math.abs

private val AvatarSize = 48.dp
private val HeaderMinHeight = 72.dp
private val SwitchRowMinHeight = 64.dp
private val SegmentGap = 2.dp
private val SegmentPadding = 3.dp
private val SegmentMinHeight = 48.dp
private const val STACK_FONT_SCALE = 1.5f
private val CaretSize = 18.dp

// --- Account header -----------------------------------------------------------------------------------------------

@Composable
internal fun AccountHeader(email: String?, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .padding(horizontal = VytaSpacing.Screen)
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .heightIn(min = HeaderMinHeight)
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                .testTag(ProfileTags.ACCOUNT_HEADER),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(
                        AvatarSize,
                    ).clip(VytaShapes.Card)
                    .background(colors.accentSoft)
                    .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = email?.firstOrNull()?.uppercase().orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                color = colors.accentText,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.profile_signed_in_as),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            // An address of any length wraps at the @ and inside the name instead of pushing the layout.
            Text(text = email.orEmpty(), style = MaterialTheme.typography.titleSmall, color = colors.ink)
        }
    }
}

/**
 * Group heading aligned with the text inside the cards (card inset + the card's own text inset, 24 dp in the
 * board), with air above it and a tight gap to its card.
 */
@Composable
private fun ProfileGroupLabel(text: String) {
    GroupLabel(
        text = text,
        modifier = Modifier.padding(start = VytaSpacing.Screen, bottom = VytaSpacing.Xs),
    )
}

// --- Goal ---------------------------------------------------------------------------------------------------------

@Composable
internal fun GoalSection(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    ProfileGroupLabel(stringResource(R.string.profile_section_goal))
    val plan = state.plan
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) {
        when {
            !state.loaded -> LoadingRow()
            plan != null -> GoalCard(plan, onEvent)
            else -> NoGoalCard { onEvent(ProfileEvent.EditGoal) }
        }
    }
}

@Composable
private fun LoadingRow() {
    Box(Modifier.fillMaxWidth().heightIn(min = HeaderMinHeight))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalCard(plan: PlanSummary, onEvent: (ProfileEvent) -> Unit) {
    val colors = VytaTheme.colors
    val editDescription = stringResource(R.string.profile_goal_edit_description)
    Column(
        modifier = Modifier.padding(VytaSpacing.L).testTag(ProfileTags.PLAN_CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        // Wraps at large fonts: the button drops below the name instead of squeezing it.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f, fill = true)) {
                Text(text = goalName(plan.goalType), style = MaterialTheme.typography.titleLarge, color = colors.ink)
                Text(text = goalSub(plan), style = MaterialTheme.typography.bodySmall, color = colors.sec)
            }
            Text(
                text = stringResource(R.string.profile_goal_edit_short),
                style = MaterialTheme.typography.labelMedium,
                color = colors.ink,
                modifier =
                    Modifier
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .clip(VytaShapes.Button)
                        .background(colors.accentSoft)
                        .clickable(role = Role.Button, onClick = { onEvent(ProfileEvent.EditGoal) })
                        .semantics { contentDescription = editDescription }
                        // Centred in the 48 dp pill: a bare Text taller than its line would sit at the top.
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S)
                        .testTag(ProfileTags.EDIT_GOAL),
            )
        }
        val target = plan.targetWeightKg
        if (target != null) {
            HorizontalDivider(color = colors.emptyLine)
            TargetBlock(plan, target)
        }
        WeightLine(plan, onOpenProgress = { onEvent(ProfileEvent.OpenProgress) })
    }
}

@Composable
private fun goalName(type: GoalType): String =
    stringResource(
        when (type) {
            GoalType.CUT -> R.string.profile_goal_name_cut
            GoalType.GAIN -> R.string.profile_goal_name_gain
            GoalType.MAINTAIN -> R.string.profile_goal_name_maintain
        },
    )

@Composable
private fun goalSub(plan: PlanSummary): String {
    val rate = NumberFormat.decimal(abs(plan.rateKgPerWeek), 1)
    val tag = plan.paceTag?.let { stringResource(it.label()) }.orEmpty()
    return when (plan.goalType) {
        GoalType.CUT -> stringResource(R.string.profile_goal_sub_cut, rate, tag)
        GoalType.GAIN -> stringResource(R.string.profile_goal_sub_gain, rate, tag)
        GoalType.MAINTAIN -> stringResource(R.string.profile_goal_sub_maintain)
    }
}

internal fun PaceTag.label(): Int =
    when (this) {
        PaceTag.SOFT -> R.string.pace_tag_soft
        PaceTag.USUAL -> R.string.pace_tag_usual
        PaceTag.FAST -> R.string.pace_tag_fast
    }

@Composable
private fun TargetBlock(plan: PlanSummary, target: Double) {
    val date = plan.expectedGoalDate
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        Text(
            text = stringResource(R.string.profile_goal_target_label),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
        VytaNumberText(
            value = formatWeight(target),
            unit =
                if (date != null) {
                    stringResource(R.string.profile_goal_target_unit, formatDayMonth(date, plan.goalDateNeedsYear))
                } else {
                    stringResource(R.string.profile_goal_target_unit_no_date)
                },
            style = MaterialTheme.typography.headlineMedium,
        )
        if (date != null) {
            Text(
                text = stringResource(R.string.profile_goal_date_note),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

/**
 * "Вес при расчёте 80,5 кг · 24 нояб  Прогресс >": the weight and the day of the plan in force, because that is the
 * weight the norm was calculated from; the whole row opens the progress tab.
 */
@Composable
private fun WeightLine(plan: PlanSummary, onOpenProgress: () -> Unit) {
    val weight = plan.weightKg ?: return
    val colors = VytaTheme.colors
    val resources = LocalResources.current
    val day = plan.weightRecordedOn
    val value = formatWeight(weight)
    val spoken = stringResource(R.string.profile_weight_at_plan_description, resources.spokenKg(weight))
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Control)
                .clickable(role = Role.Button, onClick = onOpenProgress)
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .testTag(ProfileTags.PROGRESS_LINK),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The weight is the number of the line: ink and semibold; the words around it are quiet.
        val shown = resources.getString(R.string.progress_weight_value, value)
        val full =
            if (day != null) {
                stringResource(R.string.profile_weight_at_plan, shown, resources.shortDate(day))
            } else {
                stringResource(R.string.profile_weight_at_plan_undated, shown)
            }
        val start = full.indexOf(shown)
        Text(
            text =
                buildAnnotatedString {
                    append(full)
                    if (start >= 0) {
                        addStyle(
                            SpanStyle(color = colors.ink, fontWeight = FontWeight.SemiBold),
                            start,
                            start + shown.length,
                        )
                    }
                },
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
            modifier = Modifier.weight(1f).testTag(ProfileTags.PLAN_WEIGHT),
        )
        Text(
            text = stringResource(R.string.profile_to_progress),
            style = MaterialTheme.typography.labelMedium,
            color = colors.accentText,
        )
        Icon(
            painter = painterResource(R.drawable.ic_ph_caret_right),
            contentDescription = null,
            tint = colors.accentText,
            modifier = Modifier.size(CaretSize),
        )
    }
}

@Composable
private fun NoGoalCard(onCalculate: () -> Unit) {
    Column(
        modifier = Modifier.padding(VytaSpacing.L).testTag(ProfileTags.NO_PLAN_CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            text = stringResource(R.string.profile_no_goal_title),
            style = MaterialTheme.typography.titleLarge,
            color = VytaTheme.colors.ink,
        )
        Text(
            text = stringResource(R.string.profile_no_goal_body),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
        VytaPrimaryButton(
            text = stringResource(R.string.profile_no_goal_action),
            onClick = onCalculate,
            modifier = Modifier.fillMaxWidth().testTag(ProfileTags.EDIT_GOAL),
        )
    }
}

// --- Nutrition ----------------------------------------------------------------------------------------------------

@Composable
internal fun NutritionSection(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    ProfileGroupLabel(stringResource(R.string.profile_section_nutrition))
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen).testTag(ProfileTags.NUTRITION_CARD)) {
        val plan = state.plan
        if (state.loaded && plan != null) {
            NormBlock(plan)
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = VytaSpacing.L),
                color = VytaTheme.colors.emptyLine,
            )
            NavRow(
                title = stringResource(R.string.profile_protein_title),
                hint = stringResource(R.string.profile_protein_hint, plan.proteinG),
                value = stringResource(R.string.profile_protein_value, NumberFormat.decimal(plan.proteinGPerKg, 1)),
                onClick = { onEvent(ProfileEvent.EditProtein) },
                modifier = Modifier.testTag(ProfileTags.PROTEIN_ROW),
            )
        }
        NavRow(
            title = stringResource(R.string.profile_water_title),
            hint = stringResource(R.string.profile_water_hint),
            value = stringResource(R.string.profile_water_value, formatLitres(state.waterGoalMl)),
            onClick = { onEvent(ProfileEvent.EditWater) },
            modifier = Modifier.testTag(ProfileTags.WATER_ROW),
        )
        NavRow(
            title = stringResource(R.string.profile_meals_title),
            hint =
                state.mealNames
                    .joinToString(
                        ", ",
                    ).lowercase()
                    .ifEmpty { stringResource(R.string.profile_meals_hint_empty) },
            value =
                state.mealNames.size
                    .takeIf { it > 0 }
                    ?.toString(),
            onClick = { onEvent(ProfileEvent.OpenMeals) },
            modifier = Modifier.testTag(ProfileTags.MEALS_ROW),
        )
        SwitchRow(
            title = stringResource(R.string.profile_details_title_v8),
            hint = stringResource(R.string.profile_details_hint_v8),
            checked = state.alwaysShowDetails,
            onChange = { onEvent(ProfileEvent.SetDetails(it)) },
            tag = ProfileTags.DETAILS_SWITCH,
        )
    }
}

@Composable
private fun NormBlock(plan: PlanSummary) {
    val colors = VytaTheme.colors
    Column(
        modifier = Modifier.padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Text(
            text = stringResource(R.string.profile_norm_title),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
        VytaNumberText(
            value = NumberFormat.integer(plan.kcalTarget),
            unit = stringResource(R.string.profile_norm_kcal),
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = stringResource(R.string.profile_norm_macros, plan.proteinG, plan.fatG, plan.carbG),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.macro,
        )
    }
}

private fun formatLitres(ml: Int): String = litresText(ml)

@Composable
private fun SwitchRow(
    title: String,
    hint: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    tag: String,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SwitchRowMinHeight)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .padding(start = VytaSpacing.L, end = VytaSpacing.M, top = VytaSpacing.S, bottom = VytaSpacing.S)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            Text(text = hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
        // The row carries the toggle semantics; the switch itself is only the picture.
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.clearAndSetSemantics {},
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = colors.accent,
                    checkedThumbColor = colors.onAccent,
                    checkedBorderColor = colors.accent,
                    uncheckedTrackColor = Color.Transparent,
                    uncheckedThumbColor = colors.line,
                    uncheckedBorderColor = colors.line,
                ),
        )
    }
}

// --- Notifications and theme --------------------------------------------------------------------------------------

@Composable
internal fun NotificationsSection(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    ProfileGroupLabel(stringResource(R.string.profile_section_notifications))
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) {
        NavRow(
            title = stringResource(R.string.profile_reminders_title),
            hint = stringResource(R.string.profile_reminders_hint),
            value =
                state.reminders.total.takeIf { it > 0 }?.let {
                    stringResource(R.string.profile_reminders_value, state.reminders.enabled, it)
                },
            onClick = { onEvent(ProfileEvent.OpenReminders) },
            modifier = Modifier.testTag(ProfileTags.REMINDERS_ROW),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = VytaSpacing.L), color = VytaTheme.colors.emptyLine)
        ThemePicker(state.themeMode) { onEvent(ProfileEvent.SelectTheme(it)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val colors = VytaTheme.colors
    // At large fonts three labels cannot share a row: a vertical radio list reads and taps better than wrapping.
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    Column(
        modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            text = stringResource(R.string.profile_theme_title),
            style = MaterialTheme.typography.titleSmall,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        val container =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(SegmentPadding)
                .selectableGroup()
        if (stacked) {
            Column(modifier = container, verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                ThemeMode.entries.forEach { ThemeOption(it, it == selected, { onSelect(it) }, Modifier.fillMaxWidth()) }
            }
        } else {
            FlowRow(
                modifier = container,
                horizontalArrangement = Arrangement.spacedBy(SegmentGap),
                verticalArrangement = Arrangement.spacedBy(SegmentGap),
            ) {
                ThemeMode.entries.forEach { ThemeOption(it, it == selected, { onSelect(it) }, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ThemeOption(
    mode: ThemeMode,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    // The cell is at least 48 dp tall; the label is centred in it (a bare Text would sit at the top).
    Box(
        modifier =
            modifier
                .heightIn(min = SegmentMinHeight)
                .clip(VytaShapes.Chip)
                .background(if (isSelected) colors.accent else Color.Transparent)
                .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
                // Narrow side padding: three equal cells on 360 dp, and "Системная" must not break inside the word.
                .padding(horizontal = VytaSpacing.Xs, vertical = VytaSpacing.S)
                .testTag(ProfileTags.theme(mode)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(mode.label()),
            style = MaterialTheme.typography.labelMedium,
            color = if (isSelected) colors.onAccent else colors.ink,
            textAlign = TextAlign.Center,
        )
    }
}

private fun ThemeMode.label(): Int =
    when (this) {
        ThemeMode.SYSTEM -> R.string.profile_theme_system
        ThemeMode.LIGHT -> R.string.profile_theme_light
        ThemeMode.DARK -> R.string.profile_theme_dark
    }

// --- Data and account ---------------------------------------------------------------------------------------------

@Composable
internal fun DataSection(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    val colors = VytaTheme.colors
    val enabled = state.loaded
    val fullCard = state.loaded && (state.sync is SyncSectionState.Failed || state.sync is SyncSectionState.Rejected)
    ProfileGroupLabel(stringResource(R.string.profile_section_data))
    if (fullCard) SyncStatus(state, onEvent)
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) {
        if (!fullCard) {
            SyncStatus(state, onEvent)
            Divider()
        }
        NavRow(
            title = stringResource(R.string.profile_photo_consent_title),
            hint = stringResource(R.string.profile_photo_consent_hint),
            soon = true,
            icon = R.drawable.ic_ph_camera,
            onClick = { onEvent(ProfileEvent.PhotoConsentSoon) },
            modifier = Modifier.testTag(ProfileTags.PHOTO_SOON),
        )
        Divider()
        NavRow(
            icon = R.drawable.ic_ph_cloud_arrow_down,
            title = stringResource(R.string.profile_export_title),
            hint = stringResource(R.string.profile_export_hint),
            onClick = { onEvent(ProfileEvent.OpenExport) },
            enabled = enabled,
            modifier = Modifier.testTag(ProfileTags.EXPORT),
        )
        Divider()
        NavRow(
            icon = R.drawable.ic_ph_key,
            title = stringResource(R.string.profile_password_title),
            hint = stringResource(R.string.profile_password_hint),
            onClick = { onEvent(ProfileEvent.ChangePassword) },
            enabled = enabled,
            modifier = Modifier.testTag(ProfileTags.CHANGE_PASSWORD),
        )
        Divider()
        NavRow(
            icon = R.drawable.ic_ph_info,
            title = stringResource(R.string.profile_about_title_v8),
            hint = stringResource(R.string.profile_about_hint),
            onClick = { onEvent(ProfileEvent.OpenAbout) },
            modifier = Modifier.testTag(ProfileTags.ABOUT),
        )
        if (state.account?.isAdmin == true) {
            Divider()
            NavRow(
                icon = R.drawable.ic_ph_shield_check,
                title = stringResource(R.string.profile_admin_title),
                hint = stringResource(R.string.profile_admin_hint_v8),
                onClick = { onEvent(ProfileEvent.OpenAdmin) },
                iconTint = colors.accentText,
                modifier = Modifier.testTag(ProfileTags.ADMIN),
            )
        }
    }
    // Sign-out alone, and deleting the account at the very bottom, away from everything one taps by habit.
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.M)) {
        NavRow(
            icon = R.drawable.ic_ph_sign_out,
            title = stringResource(R.string.profile_sign_out_v8),
            onClick = { onEvent(ProfileEvent.SignOutClicked) },
            chevron = false,
            enabled = enabled,
            modifier = Modifier.testTag(ProfileTags.SIGN_OUT),
        )
    }
    SurfaceCard(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) {
        NavRow(
            icon = R.drawable.ic_ph_trash,
            title = stringResource(R.string.profile_delete_title),
            hint = stringResource(R.string.profile_delete_hint),
            onClick = { onEvent(ProfileEvent.DeleteAccount) },
            chevron = false,
            enabled = enabled,
            titleColor = colors.error,
            iconTint = colors.error,
            modifier = Modifier.testTag(ProfileTags.DELETE),
        )
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(modifier = Modifier.padding(horizontal = VytaSpacing.L), color = VytaTheme.colors.emptyLine)
}

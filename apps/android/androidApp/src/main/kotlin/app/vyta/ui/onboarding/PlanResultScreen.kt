@file:Suppress("TooManyFunctions", "MagicNumber")

package app.vyta.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.shared.presentation.onboarding.OnboardingStep
import app.vyta.shared.presentation.onboarding.OnboardingUiState
import app.vyta.shared.presentation.onboarding.PlanPreview
import app.vyta.shared.presentation.onboarding.SaveError
import app.vyta.ui.auth.AuthFrame
import app.vyta.ui.auth.AuthHeader
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaHeroNumber
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.vytaDashedBorder
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private val DateCardBorder = 1.5.dp
private val MacroValueSize = 20.sp
private const val OPEN_ROTATION = 90f
private const val STACK_FONT_SCALE = 1.5f

@Composable
fun PlanResultScreen(
    state: OnboardingUiState,
    onEvent: (OnboardingEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plan = state.preview ?: return
    AuthFrame(
        onBack = { onEvent(OnboardingEvent.Back) },
        modifier = modifier,
        bottomBar = {
            VytaPrimaryButton(
                text = stringResource(R.string.plan_start),
                onClick = { onEvent(OnboardingEvent.StartDiary) },
                busyLabel = if (state.saving) stringResource(R.string.plan_start_busy) else null,
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.PLAN_START),
            )
        },
    ) {
        AuthHeader(title = stringResource(R.string.plan_title), subtitle = planSubtitle(plan))
        if (state.saveError != null) {
            // FAILED only: a refused target or pace is not helped by trying the same thing again.
            VytaBanner(
                text = stringResource(R.string.plan_save_error),
                icon = R.drawable.ic_ph_warning_circle,
                // A transient local write failure: retry sits right where the message is.
                action =
                    if (state.saveError == SaveError.FAILED) {
                        VytaBannerAction(stringResource(R.string.common_retry)) { onEvent(OnboardingEvent.StartDiary) }
                    } else {
                        null
                    },
                tone = VytaBannerTone.Error,
                modifier = Modifier.fillMaxWidth().testTag(OnboardingTags.PLAN_SAVE_ERROR),
            )
        }
        NormCard(plan)
        GoalDateCard(plan, state.today, state.weightKg)
        PlanWarnings(plan)
        if (plan.goal == GoalChoice.MAINTAIN || plan.targetWeightKg == null) EstimateNote()
        HowCalculated(plan)
    }
}

@Composable
private fun planSubtitle(plan: PlanPreview): String {
    val pace = paceText(abs(plan.kgPerWeek))
    val target = plan.targetWeightKg?.let { stringResource(R.string.plan_subtitle_goal_line, kgText(it)) }
    val line =
        when (plan.goal) {
            GoalChoice.CUT -> stringResource(R.string.plan_subtitle_cut, pace)
            GoalChoice.GAIN -> stringResource(R.string.plan_subtitle_gain, pace)
            GoalChoice.MAINTAIN -> stringResource(R.string.plan_subtitle_maintain)
        }
    // Two lines: the pace, then the target, so neither is broken in the middle of a phrase.
    return listOfNotNull(line, target.takeIf { plan.goal != GoalChoice.MAINTAIN }).joinToString("\n")
}

@Composable
private fun NormCard(plan: PlanPreview) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(colors.surf)
                .padding(VytaSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        Text(
            text = stringResource(R.string.plan_norm_label),
            style = MaterialTheme.typography.titleSmall,
            color = colors.sec,
        )
        VytaHeroNumber(
            value = NumberFormat.integer(plan.kcal),
            unit = stringResource(R.string.plan_kcal_unit),
            modifier = Modifier.testTag(OnboardingTags.PLAN_KCAL),
        )
        HorizontalDivider(color = colors.dockLine)
        val macros =
            listOf(
                stringResource(R.string.plan_macro_protein) to plan.proteinG,
                stringResource(R.string.plan_macro_fat) to plan.fatG,
                stringResource(R.string.plan_macro_carb) to plan.carbG,
            )
        if (LocalDensity.current.fontScale >= STACK_FONT_SCALE) {
            // Large fonts: three columns would break "Углеводы"; rows read label left, figure right.
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                macros.forEach { (label, grams) -> MacroRow(label, grams) }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M), modifier = Modifier.fillMaxWidth()) {
                macros.forEach { (label, grams) -> MacroFigure(label, grams, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MacroRow(label: String, grams: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = VytaTheme.colors.sec)
        VytaNumberText(
            value = NumberFormat.integer(grams),
            unit = stringResource(R.string.plan_macro_unit),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = MacroValueSize, fontWeight = FontWeight.Bold),
            unitStyle = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun MacroFigure(
    label: String,
    grams: Int,
    modifier: Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
        VytaNumberText(
            value = grams,
            unit = stringResource(R.string.plan_macro_unit),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = MacroValueSize, fontWeight = FontWeight.Bold),
            unitStyle = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * The date is an estimate, so the card is dashed like every unconfirmed thing in the app. The pace in the sentence
 * is the EFFECTIVE one (what the final norm really gives), not the requested one.
 */
@Composable
private fun GoalDateCard(
    plan: PlanPreview,
    today: LocalDate?,
    weightKg: Double,
) {
    val date = plan.goalDate ?: return
    val target = plan.targetWeightKg ?: return
    val diff = plan.diffKg ?: return
    val colors = VytaTheme.colors
    val sign = if (plan.effectiveKgPerWeek < 0) "−" else "+"
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .vytaDashedBorder(colors.line, VytaShapes.Card, DateCardBorder)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            text =
                stringResource(
                    R.string.plan_goal_date_title,
                    kgText(target),
                    goalDateText(date, plan.goalDateShowYear),
                ),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.ink,
        )
        Text(
            text =
                stringResource(
                    R.string.plan_goal_date_body,
                    kgText(diff),
                    sign + paceText(abs(plan.effectiveKgPerWeek)),
                    kgText(weightKg),
                    today?.let { dayMonthText(it) }.orEmpty(),
                ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
    }
}

@Composable
private fun EstimateNote() {
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        Text(
            text = stringResource(R.string.plan_estimate_title),
            style = MaterialTheme.typography.titleSmall,
            color = VytaTheme.colors.ink,
        )
        Text(
            text = stringResource(R.string.plan_estimate_body),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
    }
}

@Composable
private fun PlanWarnings(plan: PlanPreview) {
    plan.warnings.forEach { warning ->
        val text =
            when (warning) {
                is PlanWarning.CarbsNegative -> {
                    stringResource(R.string.plan_warning_carbs)
                }

                is PlanWarning.BelowFloor -> {
                    if (warning.clamped) {
                        stringResource(R.string.plan_warning_floor_raised, NumberFormat.integer(warning.floorKcal))
                    } else {
                        stringResource(R.string.plan_warning_below_floor, NumberFormat.integer(warning.floorKcal))
                    }
                }

                PlanWarning.TargetUnreachable -> {
                    stringResource(R.string.plan_warning_unreachable)
                }

                is PlanWarning.BelowHardMinimum, is PlanWarning.RateTooAggressive -> {
                    null
                }
            }
        if (text != null) VytaBanner(text = text, icon = R.drawable.ic_ph_info, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Collapsed by default ("Как посчитали ▸"): the number is the hero, the calculation is one tap away for whoever
 * wants to check it.
 */
@Composable
private fun HowCalculated(plan: PlanPreview, startOpen: Boolean = false) {
    val colors = VytaTheme.colors
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .toggleable(value = open, role = Role.Button, onValueChange = { open = it })
                    .testTag(OnboardingTags.PLAN_HOW),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.plan_how_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.plan_how_formula),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.rotate(if (open) OPEN_ROTATION else 0f),
            )
        }
        if (!open) return@Column
        HowRow(stringResource(R.string.plan_how_bmr), plan.bmrKcal.roundToInt())
        HowRow(
            stringResource(R.string.plan_how_activity, activityName(plan.activity)),
            null,
            factor =
                stringResource(
                    R.string.plan_how_factor,
                    NumberFormat.decimal(plan.activity.multiplier, 2).trimEnd('0').trimEnd(','),
                ),
        )
        HowRow(stringResource(R.string.plan_how_tdee), plan.tdeeKcal.roundToInt())
        if (plan.goal != GoalChoice.MAINTAIN) {
            val pace = paceText(abs(plan.kgPerWeek))
            val label =
                if (plan.goal == GoalChoice.CUT) {
                    stringResource(R.string.plan_how_delta_cut, pace)
                } else {
                    stringResource(R.string.plan_how_delta_gain, pace)
                }
            HowRow(label, abs(plan.deltaKcal).roundToInt())
        }
        val clamp = plan.warnings.filterIsInstance<PlanWarning.BelowFloor>().firstOrNull { it.clamped }
        if (clamp != null) {
            // The floor decided the norm: say so instead of showing a rounding step that did not happen.
            HowRow(stringResource(R.string.plan_how_floor), plan.kcal)
        } else {
            // The raw result before rounding, e.g. "2 153, округляем до 10 ккал": the norm is never a surprise.
            val raw = (plan.tdeeKcal + plan.deltaKcal).roundToInt()
            HowRow(stringResource(R.string.plan_how_round, NumberFormat.integer(raw)), plan.kcal)
        }
        Text(
            text = stringResource(R.string.plan_how_footer, NumberFormat.integer(plan.kcal)),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
    }
}

@Composable
private fun HowRow(
    label: String,
    kcal: Int?,
    factor: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
            modifier = Modifier.weight(1f),
        )
        if (factor !=
            null
        ) {
            Text(text = factor, style = MaterialTheme.typography.titleSmall, color = VytaTheme.colors.ink)
        }
        if (kcal != null) {
            Text(
                text = stringResource(R.string.plan_how_value, NumberFormat.integer(kcal)),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
        }
    }
}

private val previewToday = LocalDate(2026, 11, 29)

private fun previewPlan(
    goal: GoalChoice = GoalChoice.CUT,
    target: Double? = 72.0,
    date: LocalDate? = LocalDate(2027, 2, 28),
    warnings: List<PlanWarning> = emptyList(),
) = PlanPreview(
    kcal = 2_150,
    proteinG = 141,
    fatG = 63,
    carbG = 255,
    goal = goal,
    kgPerWeek = if (goal == GoalChoice.MAINTAIN) 0.0 else -0.5,
    effectiveKgPerWeek = if (goal == GoalChoice.MAINTAIN) 0.0 else -0.5,
    targetWeightKg = target,
    goalDate = date,
    goalDateShowYear = false,
    diffKg = target?.let { 6.4 },
    bmrKcal = 1_744.0,
    tdeeKcal = 2_703.2,
    activity = ActivityLevel.MODERATE,
    deltaKcal = -550.0,
    warnings = warnings,
)

private fun previewState(plan: PlanPreview) =
    OnboardingUiState(step = OnboardingStep.RESULT, weightKg = 78.4, today = previewToday, preview = plan)

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PlanResultPreview() {
    VytaTheme { PlanResultScreen(previewState(previewPlan()), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PlanResultHoldPreview() {
    VytaTheme { PlanResultScreen(previewState(previewPlan(GoalChoice.MAINTAIN, null, null)), {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun PlanResultWarningsPreview() {
    val warnings = listOf(PlanWarning.BelowFloor(1_110, 1_210, clamped = true), PlanWarning.CarbsNegative(40))
    VytaTheme {
        PlanResultScreen(
            previewState(previewPlan(warnings = warnings)).copy(saveError = SaveError.FAILED),
            {},
        )
    }
}

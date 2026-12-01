@file:Suppress("TooManyFunctions") // the two sheets of the norm card and their small parts

package app.vyta.ui.components

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.weight.NormReason
import app.vyta.shared.weight.NormSuggestion
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.progress.longDate
import app.vyta.ui.progress.shortDate
import app.vyta.ui.progress.signedKcal
import app.vyta.ui.progress.signedWeight
import app.vyta.ui.settings.sheetCardColor
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.daysUntil
import kotlin.math.roundToInt

private val LimitIconSize = 24.dp
private val LimitGlyphSize = 16.dp
private val SheetContentPadding = VytaSpacing.L

/**
 * "Поставить норму 1 420 ккал?": the explicit step below the calorie floor. Calm, names the number, and the safe
 * action is the primary one; nothing is saved until "Поставить" is pressed.
 */
@Composable
fun BelowFloorSheet(suggestion: NormSuggestion, onEvent: (NormEvent) -> Unit) {
    val floor = suggestion.belowFloor ?: return
    VytaBottomSheet(onDismiss = { onEvent(NormEvent.CloseBelowFloor) }) { dismiss ->
        BelowFloorContent(
            suggestion = suggestion,
            onSafe = {
                // The floor value is the norm to keep: already the norm (a hold), or the proposal the card shows.
                dismiss { onEvent(if (suggestion.isFloorHold()) NormEvent.Keep else NormEvent.Accept) }
            },
            onSet = { dismiss { onEvent(NormEvent.ConfirmBelowFloor) } },
            kcal = floor.kcal,
        )
    }
}

@Composable
fun BelowFloorContent(
    suggestion: NormSuggestion,
    kcal: Int,
    onSafe: () -> Unit,
    onSet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val floor = suggestion.belowFloor ?: return
    val colors = VytaTheme.colors
    val floorText = NumberFormat.integer(floor.floorKcal)
    val kcalText = NumberFormat.integer(kcal)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SheetContentPadding, vertical = VytaSpacing.M)
                .testTag(NormTags.FLOOR_SHEET),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            text = stringResource(R.string.norm_floor_title, kcalText),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.norm_floor_body, floorText, kcalText),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
        )
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(VytaShapes.Control)
                    .background(sheetCardColor())
                    .padding(horizontal = VytaSpacing.M + 2.dp, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
        ) {
            Text(
                text = stringResource(R.string.norm_floor_change_label),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            VytaNumberText(
                value =
                    stringResource(
                        R.string.norm_floor_change_value,
                        NumberFormat.integer(suggestion.previousKcal),
                        kcalText,
                    ),
                unit = stringResource(R.string.norm_from_to_unit),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
            )
            Text(
                text = LocalResources.current.getString(R.string.norm_macros, floor.proteinG, floor.fatG, floor.carbG),
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink,
            )
        }
        floor.warnings.forEach { FloorWarning(it, floor.kcal) }
        VytaPrimaryButton(
            text = stringResource(R.string.norm_floor_keep, floorText),
            onClick = onSafe,
            modifier = Modifier.fillMaxWidth().testTag(NormTags.FLOOR_KEEP),
        )
        VytaOutlineButton(
            text = stringResource(R.string.norm_floor_set, kcalText),
            onClick = onSet,
            size = VytaButtonSize.Large,
            modifier = Modifier.fillMaxWidth().testTag(NormTags.FLOOR_SET),
        )
    }
}

/** "Как посчитали норму": the window, the numbers behind the proposal and which limits applied. */
@Composable
fun NormDetailsSheet(suggestion: NormSuggestion, onClose: () -> Unit) {
    VytaBottomSheet(onDismiss = onClose) { dismiss ->
        NormDetailsContent(suggestion, onClose = { dismiss(null) })
    }
}

@Composable
fun NormDetailsContent(
    suggestion: NormSuggestion,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SheetContentPadding, vertical = VytaSpacing.M)
                .testTag(NormTags.DETAILS_SHEET),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.norm_details_title),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                    stringResource(
                        R.string.norm_details_sub,
                        resources.longDate(suggestion.effectiveFrom),
                        resources.dateRange(suggestion),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        Column {
            detailRows(resources, suggestion).forEach { (label, value) -> DetailRow(label, value) }
        }
        Text(
            text = stringResource(R.string.norm_details_limits),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.ink,
        )
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            limitRows(resources, suggestion).forEach { LimitRow(it) }
        }
        VytaOutlineButton(
            text = stringResource(R.string.norm_details_close),
            onClick = onClose,
            size = VytaButtonSize.Large,
            modifier = Modifier.fillMaxWidth().testTag(NormTags.DETAILS_CLOSE),
        )
    }
}

private fun Resources.dateRange(s: NormSuggestion): String =
    getString(R.string.progress_date_range, shortDate(s.windowStart), shortDate(s.windowEnd))

@Suppress("LongMethod") // one row per line of the board, nothing to extract
private fun detailRows(resources: Resources, s: NormSuggestion): List<Pair<String, String>> {
    val days = s.windowDays()
    val span = s.trendSpanDays
    val config = GoalsConfig()
    val dailyDelta = config.dailyDelta(s.rateKgPerWeek).roundToInt()
    return listOf(
        resources.getString(R.string.norm_details_period) to
            resources.getString(
                R.string.norm_details_period_value,
                resources.dateRange(s),
                resources.getQuantityString(R.plurals.progress_period_days, days, days),
            ),
        resources.getString(R.string.norm_details_intake) to
            resources.getQuantityString(
                R.plurals.norm_details_intake_value,
                s.completeDays,
                NumberFormat.integer(s.avgIntakeKcal.roundToInt()),
                s.completeDays,
            ),
        resources.getString(R.string.norm_details_trend) to
            resources.getString(
                R.string.norm_details_trend_value,
                formatWeight(s.trendStartKg),
                formatWeight(s.trendEndKg),
                signedWeight(s.trendEndKg - s.trendStartKg),
                resources.getQuantityString(R.plurals.progress_period_days, span, span),
            ),
        resources.getString(R.string.norm_details_observed) to
            resources.getString(
                R.string.norm_details_observed_value,
                NumberFormat.integer(s.tdeeObserved.roundToInt()),
            ),
        resources.getString(R.string.norm_details_smoothed) to
            resources.getString(
                R.string.norm_details_smoothed_value,
                NumberFormat.integer(s.tdeeSmoothed.roundToInt()),
            ),
        resources.getString(R.string.norm_details_used) to
            resources.getString(
                R.string.norm_details_used_value,
                NumberFormat.integer(s.tdeeNew.roundToInt()),
                NumberFormat.integer(s.tdeePrevious.roundToInt()),
            ),
        resources.getString(R.string.norm_details_bmr) to
            resources.getString(
                R.string.norm_details_bmr_value,
                NumberFormat.integer(s.bmr.roundToInt()),
                formatWeight(s.trendWeightKg),
            ),
        resources.getString(R.string.norm_details_pace) to
            resources.getString(
                R.string.norm_details_pace_value,
                signedWeight(s.rateKgPerWeek),
                signedKcal(dailyDelta),
            ),
        resources.getString(R.string.norm_details_result) to resources.newNormLine(s, dailyDelta),
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = VytaTheme.colors.emptyLine)
        Column(
            modifier = Modifier.padding(vertical = VytaSpacing.S),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = VytaTheme.colors.ink,
            )
        }
    }
}

private data class Limit(
    val title: String,
    val sub: String?,
    val applied: Boolean,
)

private fun limitRows(resources: Resources, s: NormSuggestion): List<Limit> {
    val config = GoalsConfig()
    val weekly = NormReason.WEEKLY_CHANGE_LIMITED in s.reasons
    val bmrBound = NormReason.BMR_RANGE_LIMITED in s.reasons || NormReason.BMR_BOUND_OVERRODE_WEEKLY_LIMIT in s.reasons
    val floor = s.belowFloor
    val weeklyKcal = config.maxWeeklyChangeKcal.roundToInt()
    return listOf(
        Limit(
            resources.getString(
                if (weekly) R.string.norm_limit_weekly_applied else R.string.norm_limit_weekly_free,
                weeklyKcal,
            ),
            null,
            weekly,
        ),
        Limit(
            resources.getString(if (bmrBound) R.string.norm_limit_bmr_applied else R.string.norm_limit_bmr_free),
            resources.getString(
                R.string.norm_limit_bmr_range,
                NumberFormat.integer((s.bmr * config.tdeeMinBmrMultiplier).roundToInt()),
                NumberFormat.integer((s.bmr * config.tdeeMaxBmrMultiplier).roundToInt()),
                NumberFormat.decimal(config.tdeeMinBmrMultiplier, 1),
                NumberFormat.decimal(config.tdeeMaxBmrMultiplier, 1),
            ),
            bmrBound,
        ),
        if (floor != null) {
            Limit(
                resources.getString(R.string.norm_limit_floor_applied),
                resources.getString(
                    if (floor.kcal <= config.hardMinKcal) {
                        R.string.norm_limit_floor_applied_hard_sub
                    } else {
                        R.string.norm_limit_floor_applied_sub
                    },
                    NumberFormat.integer(floor.floorKcal),
                    NumberFormat.integer(if (floor.kcal <= config.hardMinKcal) config.hardMinKcal else floor.kcal),
                ),
                true,
            )
        } else {
            Limit(
                resources.getString(R.string.norm_limit_floor_free),
                resources.getString(R.string.norm_limit_floor_free_sub, NumberFormat.integer(s.floorKcal)),
                false,
            )
        },
    )
}

/** A limit with a mark that is not colour alone: a check when it applied, a dash when it did not. */
@Composable
private fun LimitRow(limit: Limit) {
    val colors = VytaTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M), verticalAlignment = Alignment.Top) {
        Box(
            modifier =
                Modifier
                    .size(LimitIconSize)
                    .clip(VytaShapes.Control)
                    .background(if (limit.applied) colors.accent else sheetCardColor()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (limit.applied) R.drawable.ic_ph_check else R.drawable.ic_ph_minus),
                contentDescription = null,
                tint = if (limit.applied) colors.onAccent else colors.sec,
                modifier = Modifier.size(LimitGlyphSize),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = limit.title,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.ink,
            )
            limit.sub?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.sec) }
        }
    }
}

/** A calm, specific note: what is wrong with this norm, in the numbers of this user. */
@Composable
private fun FloorWarning(warning: PlanWarning, kcal: Int) {
    val text =
        when (warning) {
            is PlanWarning.CarbsNegative -> {
                stringResource(
                    R.string.norm_floor_carbs_warning,
                    NumberFormat.integer(kcal),
                    NumberFormat.integer(warning.shortfallKcal),
                )
            }

            is PlanWarning.RateTooAggressive -> {
                stringResource(R.string.norm_floor_rate_warning)
            }

            else -> {
                null
            }
        } ?: return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(sheetCardColor())
                .padding(VytaSpacing.M)
                .testTag(NormTags.FLOOR_WARNING),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_warning_circle),
            contentDescription = null,
            tint = VytaTheme.colors.ink,
            modifier = Modifier.size(LimitIconSize),
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.ink)
    }
}

/**
 * "2 600 − 550 = 2 050 ккал (было 2 200)": the arithmetic of the new norm. When the calorie floor then changed the
 * result the line says so: "2 600 − 1 180 = 1 420 → 1 500 ккал (нижняя граница)".
 */
internal fun Resources.newNormLine(s: NormSuggestion, dailyDelta: Int): String {
    val config = GoalsConfig()
    val raw = ((s.tdeeNew + dailyDelta) / ROUND_KCAL).roundToInt() * ROUND_KCAL
    val operator = if (dailyDelta < 0) MINUS_SIGN else PLUS_SIGN
    val base = NumberFormat.integer(s.tdeeNew.roundToInt())
    val step = NumberFormat.integer(kotlin.math.abs(dailyDelta))
    val floorChanged = s.belowFloor != null && raw < s.proposedKcal
    return if (floorChanged) {
        val note =
            getString(
                if (raw <
                    config.hardMinKcal
                ) {
                    R.string.norm_details_floor_note_hard
                } else {
                    R.string.norm_details_floor_note
                },
                NumberFormat.integer(config.hardMinKcal),
            )
        getString(
            R.string.norm_details_result_floor,
            base,
            operator,
            step,
            NumberFormat.integer(raw),
            NumberFormat.integer(s.proposedKcal),
            note,
        )
    } else {
        getString(
            R.string.norm_details_result_value,
            base,
            operator,
            step,
            NumberFormat.integer(s.proposedKcal),
            NumberFormat.integer(s.previousKcal),
        )
    }
}

private const val ROUND_KCAL = 10
private const val MINUS_SIGN = "\u2212"
private const val PLUS_SIGN = "+"

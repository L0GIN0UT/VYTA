@file:Suppress("TooManyFunctions") // one sheet in small parts

package app.vyta.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.progress.DateChoice
import app.vyta.shared.presentation.progress.SecondaryLine
import app.vyta.shared.presentation.progress.TrendConsequence
import app.vyta.shared.presentation.progress.WeighInArgs
import app.vyta.shared.presentation.progress.WeighInEffect
import app.vyta.shared.presentation.progress.WeighInError
import app.vyta.shared.presentation.progress.WeighInEvent
import app.vyta.shared.presentation.progress.WeighInSheetViewModel
import app.vyta.shared.presentation.progress.WeighInUiState
import app.vyta.shared.weight.LogWeight
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.WeighInRoute
import app.vyta.ui.profile.ResumedEffects
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.settings.SheetHost
import app.vyta.ui.settings.SheetTitle
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.math.abs
import kotlin.time.Instant

private val IconSize = 20.dp
private val BigIconSize = 22.dp
private const val VALUE_SLOT = "300,0"
private const val MILLIS_PER_DAY = 86_400_000L

/** The weigh-in sheet as a destination over the screen it was opened from. */
fun NavGraphBuilder.weighInDestination(navigator: VytaNavigator) {
    dialog<WeighInRoute>(dialogProperties = DialogProperties(usePlatformDefaultWidth = false)) { entry ->
        val route = entry.toRoute<WeighInRoute>()
        val args = WeighInArgs(route.date?.let(LocalDate::parse))
        val viewModel = koinViewModel<WeighInSheetViewModel> { parametersOf(args) }
        val outcomes = koinInject<WeighInOutcomes>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val haptics = LocalHapticFeedback.current
        SheetHost(onDismiss = navigator::back) { dismiss ->
            ResumedEffects(viewModel.effects) { effect ->
                when (effect) {
                    is WeighInEffect.Saved -> {
                        // The one place a weigh-in is "committed": a short confirming tick, then the sheet goes.
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        dismiss()
                    }

                    is WeighInEffect.Deleted -> {
                        outcomes.postDeleted(effect.undo)
                        dismiss()
                    }
                }
            }
            WeighInSheetBody(state = state, fixedDate = route.edit, onEvent = viewModel::onEvent)
        }
    }
}

/**
 * The sheet content: date, the weight with its stepper, what saving does to the trend, and the save button. With
 * [fixedDate] (editing an existing weigh-in) the date is a line of text, not a choice.
 */
@Composable
fun WeighInSheetBody(
    state: WeighInUiState,
    fixedDate: Boolean,
    onEvent: (WeighInEvent) -> Unit,
) {
    SheetTitle(
        stringResource(if (state.isEdit) R.string.weigh_in_title_edit else R.string.weigh_in_title_new),
    )
    if (fixedDate) FixedDate(state.date) else DateChoices(state, onEvent)
    WeightEntry(state, onEvent)
    val jump = state.jumpWarning
    if (jump != null) {
        JumpConfirm(delta = jump.deltaKg, weightKg = state.weightKg, onEvent = onEvent)
    } else {
        VytaPrimaryButton(
            text =
                state.weightKg?.let { stringResource(R.string.weigh_in_save, NumberFormat.decimal(it, 1)) }
                    ?: stringResource(R.string.weigh_in_save_idle),
            onClick = { onEvent(WeighInEvent.Save) },
            enabled = state.canSave,
            modifier = Modifier.fillMaxWidth().testTag(WeighInTags.SAVE),
        )
    }
    state.error?.let { ErrorLine(it) }
    if (state.isEdit) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DeleteAction(onClick = { onEvent(WeighInEvent.Delete) })
        }
    }
}

@Composable
private fun FixedDate(date: LocalDate) {
    Row(
        modifier = Modifier.heightIn(min = VytaSpacing.MinTouchTarget).testTag(WeighInTags.DATE_FIXED),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_calendar),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(IconSize),
        )
        Text(
            text = LocalResources.current.fullDay(date),
            style = MaterialTheme.typography.labelMedium,
            color = VytaTheme.colors.ink,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateChoices(state: WeighInUiState, onEvent: (WeighInEvent) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    VytaRadioChipRow(label = stringResource(R.string.weigh_in_date_group)) {
        VytaRadioChip(
            text = stringResource(R.string.weigh_in_date_today),
            selected = state.dateChoice == DateChoice.TODAY,
            onClick = { onEvent(WeighInEvent.SelectToday) },
            modifier = Modifier.weight(1f).testTag(WeighInTags.DATE_TODAY),
        )
        VytaRadioChip(
            text = stringResource(R.string.weigh_in_date_yesterday),
            selected = state.dateChoice == DateChoice.YESTERDAY,
            onClick = { onEvent(WeighInEvent.SelectYesterday) },
            modifier = Modifier.weight(1f).testTag(WeighInTags.DATE_YESTERDAY),
        )
        VytaRadioChip(
            text =
                if (state.dateChoice == DateChoice.OTHER) {
                    LocalResources.current.shortDate(state.date)
                } else {
                    stringResource(R.string.weigh_in_date_other)
                },
            selected = state.dateChoice == DateChoice.OTHER,
            onClick = { picking = true },
            modifier = Modifier.weight(1f).testTag(WeighInTags.DATE_OTHER),
            leadingIcon = R.drawable.ic_ph_calendar,
        )
    }
    if (picking) {
        WeighInDatePicker(
            selected = state.date,
            latest = state.today,
            onPick = {
                picking = false
                onEvent(WeighInEvent.PickDate(it))
            },
            onDismiss = { picking = false },
        )
    }
}

/** Material date picker: nothing after today and nothing before the year 2000 can be picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WeighInDatePicker(
    selected: LocalDate,
    latest: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = LogWeight.MIN_WEIGH_IN_DATE.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val last = latest.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() + MILLIS_PER_DAY - 1
    val pickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = selected.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis in first..last
                },
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            VytaTextButton(
                text = stringResource(R.string.weigh_in_picker_confirm),
                enabled = pickerState.selectedDateMillis != null,
                onClick = {
                    pickerState.selectedDateMillis?.let {
                        onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date)
                    }
                },
            )
        },
        dismissButton = { VytaTextButton(text = stringResource(R.string.action_cancel), onClick = onDismiss) },
    ) {
        DatePicker(state = pickerState)
    }
}

@Composable
private fun WeightEntry(state: WeighInUiState, onEvent: (WeighInEvent) -> Unit) {
    val weight = state.weightKg
    val colors = VytaTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        VytaStepper(
            label = stringResource(R.string.weigh_in_stepper_label),
            valueText = weight?.let { NumberFormat.decimal(it, 1) } ?: state.input?.takeIf { it.isNotEmpty() } ?: "—",
            unit = stringResource(R.string.weigh_in_unit),
            decrementDescription = stringResource(R.string.weigh_in_stepper_less),
            incrementDescription = stringResource(R.string.weigh_in_stepper_more),
            onDecrement = { onEvent(WeighInEvent.Decrease) },
            onIncrement = { onEvent(WeighInEvent.Increase) },
            rangeInfo =
                ProgressBarRangeInfo(
                    (weight ?: WeighInUiState.MIN_KG).toFloat(),
                    WeighInUiState.MIN_KG.toFloat()..WeighInUiState.MAX_KG.toFloat(),
                ),
            canDecrement = state.canDecrease,
            canIncrement = state.canIncrease,
            typing =
                VytaStepperTyping(
                    min = WeighInUiState.MIN_KG,
                    max = WeighInUiState.MAX_KG,
                    onValue = { onEvent(WeighInEvent.TextChanged(NumberFormat.decimal(it, 1))) },
                    actionDescription = stringResource(R.string.weigh_in_stepper_type),
                ),
            valueSlot = VALUE_SLOT,
            modifier = Modifier.fillMaxWidth().testTag(WeighInTags.STEPPER),
        )
        val consequence = consequenceText(state)
        if (consequence != null) {
            Text(
                text = consequence,
                style = MaterialTheme.typography.titleSmall,
                color = if (state.inputInvalid) colors.error else colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(WeighInTags.CONSEQUENCE),
            )
        }
        secondaryText(state)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(WeighInTags.SECONDARY),
            )
        }
    }
}

/** The one line that says what saving does to the trend, in the user's terms (the trend, not the raw scale value). */
@Composable
private fun consequenceText(state: WeighInUiState): String? =
    when {
        state.inputInvalid -> {
            stringResource(
                R.string.weigh_in_range_error,
                formatWeight(WeighInUiState.MIN_KG),
                formatWeight(WeighInUiState.MAX_KG),
            )
        }

        else -> {
            when (val c = state.consequence) {
                TrendConsequence.None -> {
                    null
                }

                is TrendConsequence.Starts -> {
                    stringResource(R.string.weigh_in_consequence_starts, formatWeight(c.weightKg))
                }

                is TrendConsequence.Moves -> {
                    stringResource(R.string.weigh_in_consequence_moves, formatWeight(c.fromKg), formatWeight(c.toKg))
                }

                is TrendConsequence.Unchanged -> {
                    stringResource(R.string.weigh_in_consequence_unchanged, formatWeight(c.trendKg))
                }
            }
        }
    }

@Composable
private fun secondaryText(state: WeighInUiState): String? =
    if (state.inputInvalid) {
        null
    } else {
        when (val line = state.secondary) {
            null -> {
                null
            }

            is SecondaryLine.Replaces -> {
                stringResource(R.string.weigh_in_secondary_replaces, formatWeight(line.oldKg))
            }

            is SecondaryLine.DiffFromLast -> {
                stringResource(
                    R.string.weigh_in_secondary_diff,
                    signedWeight(line.deltaKg),
                    formatWeight(line.lastKg),
                    LocalResources.current.agoText(line.lastDate, state.today),
                )
            }
        }
    }

/** A jump of more than a few kg is asked about once: the number can still be corrected without losing the sheet. */
@Composable
private fun JumpConfirm(
    delta: Double,
    weightKg: Double?,
    onEvent: (WeighInEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(VytaSpacing.M)
                .semantics { liveRegion = LiveRegionMode.Assertive }
                .testTag(WeighInTags.JUMP),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_warning_circle),
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(BigIconSize),
        )
        Text(
            text =
                stringResource(
                    if (delta > 0) R.string.weigh_in_jump_more else R.string.weigh_in_jump_less,
                    formatWeight(abs(delta)),
                ),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.ink,
        )
    }
    VytaPrimaryButton(
        text = stringResource(R.string.weigh_in_jump_confirm, weightKg?.let { NumberFormat.decimal(it, 1) }.orEmpty()),
        onClick = { onEvent(WeighInEvent.ConfirmJump) },
        modifier = Modifier.fillMaxWidth().testTag(WeighInTags.JUMP_CONFIRM),
    )
    VytaOutlineButton(
        text = stringResource(R.string.weigh_in_jump_fix),
        onClick = { onEvent(WeighInEvent.DismissJump) },
        size = VytaButtonSize.Large,
        modifier = Modifier.fillMaxWidth().testTag(WeighInTags.JUMP_FIX),
    )
}

@Composable
private fun ErrorLine(error: WeighInError) {
    val colors = VytaTheme.colors
    Text(
        text =
            stringResource(
                when (error) {
                    WeighInError.SAVE_FAILED -> R.string.weigh_in_error_save
                    WeighInError.DELETE_FAILED -> R.string.weigh_in_error_delete
                    WeighInError.INVALID_DATE -> R.string.weigh_in_error_date
                },
            ),
        style = MaterialTheme.typography.bodySmall,
        color = colors.error,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag(WeighInTags.ERROR),
    )
}

@Composable
private fun DeleteAction(onClick: () -> Unit) {
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.Xl)
                .testTag(WeighInTags.DELETE),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_trash),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(IconSize),
        )
        Text(
            text = stringResource(R.string.weigh_in_delete),
            style = MaterialTheme.typography.labelMedium,
            color = VytaTheme.colors.ink,
        )
    }
}

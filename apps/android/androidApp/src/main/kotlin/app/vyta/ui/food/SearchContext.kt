@file:Suppress("TooManyFunctions") // small composables of one sheet, kept together

package app.vyta.ui.food

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.LastPortion
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioGrid
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.diary.amountText
import app.vyta.ui.diary.householdQuantityText
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private val CheckSize = 24.dp
private const val MILLIS_PER_DAY = 86_400_000L

/** "Обед · сегодня", "Ужин · вчера", "Перекус · 27 ноября". */
@Composable
internal fun contextLabel(state: SearchUiState): String =
    contextLabel(state.slots.firstOrNull { it.key == state.slotKey }?.name, state.date, state.today)

/** "Перекус · сегодня": the meal (generic while unknown) and the day a food is going to. */
@Composable
internal fun contextLabel(
    mealName: String?,
    date: LocalDate,
    today: LocalDate,
): String =
    stringResource(
        R.string.search_context_chip,
        mealName ?: stringResource(R.string.diary_meal_generic),
        dayWord(date, today),
    )

@Composable
private fun dayWord(date: LocalDate, today: LocalDate): String =
    when (date) {
        today -> stringResource(R.string.search_context_today_short)
        today.minus(1, DateTimeUnit.DAY) -> stringResource(R.string.search_context_yesterday_short)
        else -> longDate(date)
    }

@Composable
private fun longDate(date: LocalDate): String =
    "${date.day} ${stringArrayResource(R.array.diary_months_genitive)[date.month.ordinal]}"

/** "125 г · 83 ккал, вчера": what was eaten last time and when. */
@Composable
internal fun lastPortionMeta(last: LastPortion, today: LocalDate): String {
    val quantity =
        when (val q = last.quantity) {
            is ItemQuantity.Mass -> {
                stringResource(R.string.diary_quantity_grams, amountText(q.grams))
            }

            is ItemQuantity.Household -> {
                householdQuantityText(q.quantity, q.unitName)
            }
        }
    val whenText =
        when (last.date) {
            today -> stringResource(R.string.search_row_last_portion_today)
            today.minus(1, DateTimeUnit.DAY) -> stringResource(R.string.search_row_last_portion_yesterday)
            else -> longDate(last.date)
        }
    return stringResource(R.string.search_row_last_portion, quantity, NumberFormat.integer(last.kcal), whenText)
}

@Composable
internal fun quickAddDescription(
    item: FoodListItem,
    last: LastPortion,
    state: SearchUiState,
): String {
    val meal =
        state.slots
            .firstOrNull { it.key == state.slotKey }
            ?.name
            ?.lowercase()
            .orEmpty()
    val quantity =
        when (val q = last.quantity) {
            is ItemQuantity.Mass -> {
                stringResource(R.string.diary_quantity_grams, amountText(q.grams))
            }

            is ItemQuantity.Household -> {
                householdQuantityText(q.quantity, q.unitName)
            }
        }
    return stringResource(R.string.search_quick_add_description, meal, item.name, quantity)
}

/**
 * "Куда записываем": the meal as chips (two to a row at large fonts) and the day as a short list ("Сегодня",
 * "Вчера", "Выбрать дату…"). Changes apply at once; "Готово" only closes, so nothing is lost by swiping it away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchContextSheet(
    state: SearchUiState,
    onChange: (slotKey: String?, date: LocalDate?) -> Unit,
    onDismiss: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    VytaBottomSheet(onDismiss = onDismiss) { dismiss ->
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                Text(
                    text = stringResource(R.string.search_context_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = VytaTheme.colors.ink,
                )
                VytaRadioGrid(
                    count = state.slots.size,
                    label = stringResource(R.string.search_context_meal),
                    labels = state.slots.map { it.name },
                ) { index, m ->
                    val slot = state.slots[index]
                    VytaRadioChip(slot.name, slot.key == state.slotKey, { onChange(slot.key, null) }, m)
                }
                DayChoices(state, onPick = { onChange(null, it) }, onPickOther = { picking = true })
            }
            HorizontalDivider(color = VytaTheme.colors.dockLine)
            VytaPrimaryButton(
                text = stringResource(R.string.search_context_done),
                onClick = { dismiss(null) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                        .testTag(FoodTags.CONTEXT_DONE),
            )
        }
    }
    if (picking) {
        ContextDatePicker(
            selected = state.date,
            latest = state.today,
            onPick = {
                picking = false
                onChange(null, it)
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun DayChoices(
    state: SearchUiState,
    onPick: (LocalDate) -> Unit,
    onPickOther: () -> Unit,
) {
    val yesterday = state.today.minus(1, DateTimeUnit.DAY)
    val other = state.date.takeIf { it != state.today && it != yesterday }
    Column(modifier = Modifier.selectableGroup()) {
        DayRow(stringResource(R.string.search_context_today, longDate(state.today)), state.date == state.today) {
            onPick(state.today)
        }
        DayRow(stringResource(R.string.search_context_yesterday, longDate(yesterday)), state.date == yesterday) {
            onPick(yesterday)
        }
        if (other !=
            null
        ) {
            DayRow(stringResource(R.string.search_context_other, longDate(other)), true) { onPick(other) }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = DayRowHeight)
                    .clickable(role = Role.Button, onClick = onPickOther),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.search_context_pick_date),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.accentText,
            )
        }
    }
}

private val DayRowHeight = 56.dp

@Composable
private fun DayRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column {
        HorizontalDivider(color = VytaTheme.colors.dockLine)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = DayRowHeight)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_ph_check),
                    contentDescription = null,
                    tint = VytaTheme.colors.accent,
                    modifier = Modifier.size(CheckSize),
                )
            }
        }
    }
}

/** The date picker of "Выбрать дату…": the past and tomorrow at most, like the diary. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextDatePicker(
    selected: LocalDate,
    latest: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val limit = latest.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() + MILLIS_PER_DAY
    val pickerState =
        rememberDatePickerState(
            initialSelectedDateMillis = selected.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= limit
                },
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            VytaTextButton(
                text = stringResource(R.string.diary_calendar_pick),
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

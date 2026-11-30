@file:Suppress("TooManyFunctions") // small composables of one sheet, kept together

package app.vyta.ui.diary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.dialog
import androidx.navigation.toRoute
import app.vyta.R
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.CopyNote
import app.vyta.shared.presentation.diary.CopyToArgs
import app.vyta.shared.presentation.diary.CopyToEffect
import app.vyta.shared.presentation.diary.CopyToEvent
import app.vyta.shared.presentation.diary.CopyToUiState
import app.vyta.shared.presentation.diary.CopyToViewModel
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioGrid
import app.vyta.ui.nav.CopyToRoute
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.preview.PhoneThemePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private val DayCell = 48.dp
private val DayCircle = 44.dp
private val DotSize = 4.dp
private val TodayBorder = 1.5.dp
private const val DAYS_IN_WEEK = 7

/** The "Копировать в…" sheet over the screen it was opened from. */
fun NavGraphBuilder.copyToDestination(navigator: VytaNavigator) {
    dialog<CopyToRoute>(dialogProperties = DialogProperties(usePlatformDefaultWidth = false)) { entry ->
        val route = entry.toRoute<CopyToRoute>()
        val args = CopyToArgs(LocalDate.parse(route.date), route.slotKey)
        val viewModel = koinViewModel<CopyToViewModel> { parametersOf(args) }
        val state by viewModel.state.collectAsStateWithLifecycle()
        LaunchedEffect(viewModel) {
            viewModel.effects.collect { effect ->
                if (effect == CopyToEffect.Done) navigator.back()
            }
        }
        VytaBottomSheet(onDismiss = navigator::back) { _ ->
            CopyToContent(state = state, onEvent = viewModel::onEvent)
        }
    }
}

/** The sheet body: title, month calendar, meal choice (for one meal), the note and the one confirming button. */
@Composable
fun CopyToContent(
    state: CopyToUiState,
    onEvent: (CopyToEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.L)
                    .padding(top = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            CopyTitle(state)
            MonthHeader(state.month, onPrevious = {
                onEvent(CopyToEvent.PreviousMonth)
            }, onNext = { onEvent(CopyToEvent.NextMonth) })
            MonthGrid(state, onPick = { onEvent(CopyToEvent.PickDate(it)) })
            if (!state.isDay) MealChoice(state, onPick = { onEvent(CopyToEvent.PickSlot(it)) })
            NoteLine(state.note)
        }
        HorizontalDivider(color = VytaTheme.colors.dockLine)
        VytaPrimaryButton(
            text = ctaText(state),
            onClick = { onEvent(CopyToEvent.Confirm) },
            enabled = state.canCopy,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = VytaSpacing.L,
                        vertical = VytaSpacing.M,
                    ).testTag(CopyTags.CONFIRM),
        )
    }
}

object CopyTags {
    const val CONFIRM = "copy_confirm"

    fun day(date: LocalDate) = "copy_day_$date"

    fun slot(key: String) = "copy_slot_$key"
}

@Composable
private fun CopyTitle(state: CopyToUiState) {
    val title =
        if (state.isDay) {
            stringResource(R.string.copy_title_day)
        } else {
            stringResource(
                R.string.copy_title_meal,
                (
                    state.sourceMealName
                        ?: stringResource(R.string.diary_meal_generic)
                ).lowercase(),
            )
        }
    val count =
        if (state.isDay) {
            pluralStringResource(R.plurals.copy_meals_count, state.sourceCount, state.sourceCount)
        } else {
            pluralStringResource(R.plurals.copy_products_count, state.sourceCount, state.sourceCount)
        }
    Column {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = VytaTheme.colors.ink)
        Text(
            text = stringResource(R.string.copy_summary, NumberFormat.integer(state.sourceKcal), count),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
        )
    }
}

@Composable
private fun MonthHeader(
    month: LocalDate,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val name = stringArrayResource(R.array.diary_months_nominative)[month.month.ordinal]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.copy_month_title, name, month.year),
            style = MaterialTheme.typography.titleMedium,
            color = VytaTheme.colors.ink,
            modifier = Modifier.weight(1f),
        )
        MonthArrow(R.drawable.ic_ph_caret_left, R.string.copy_prev_month, onPrevious)
        MonthArrow(R.drawable.ic_ph_caret_right, R.string.copy_next_month, onNext)
    }
}

@Composable
private fun MonthArrow(
    icon: Int,
    description: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(
                    VytaSpacing.MinTouchTarget,
                ).clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(description), tint = VytaTheme.colors.ink)
    }
}

@Composable
private fun MonthGrid(state: CopyToUiState, onPick: (LocalDate) -> Unit) {
    val weekdays = stringArrayResource(R.array.copy_weekdays_short)
    val monthName = stringArrayResource(R.array.diary_months_nominative)[state.month.month.ordinal]
    val monthDescription = stringResource(R.string.copy_month_description, monthName, state.month.year)
    val leading = state.month.dayOfWeek.ordinal
    val length =
        state.month
            .plus(1, DateTimeUnit.MONTH)
            .minus(1, DateTimeUnit.DAY)
            .day
    val cells = List(leading) { null } + (1..length).map { LocalDate(state.month.year, state.month.month, it) }
    Column(
        modifier = Modifier.semantics { contentDescription = monthDescription },
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Row {
            weekdays.forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        cells.chunked(DAYS_IN_WEEK).forEach { week ->
            Row {
                week.forEach { date -> DayCellView(date, state, onPick, Modifier.weight(1f)) }
                repeat(DAYS_IN_WEEK - week.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun DayCellView(
    date: LocalDate?,
    state: CopyToUiState,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    if (date == null) {
        Box(modifier.heightIn(min = DayCell))
        return
    }
    val colors = VytaTheme.colors
    val selected = date == state.target
    // Copying a whole day onto itself would only duplicate it.
    val enabled = !(state.isDay && date == state.args.date)
    val hasEntries = date in state.daysWithEntries
    val description =
        stringResource(
            R.string.copy_day_description,
            date.day,
            stringArrayResource(R.array.diary_months_genitive)[date.month.ordinal],
        ) +
            (if (date == state.today) stringResource(R.string.copy_day_today) else "") +
            (if (hasEntries) stringResource(R.string.copy_day_has_entries) else "")
    Box(
        modifier =
            modifier
                .heightIn(min = DayCell)
                .clickable(enabled = enabled, role = Role.Button) { onPick(date) }
                .semantics {
                    contentDescription = description
                    this.selected = selected
                }.testTag(CopyTags.day(date)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(DayCircle)
                    .clip(CircleShape)
                    .then(
                        when {
                            selected -> Modifier.background(colors.accent)
                            date == state.today -> Modifier.border(TodayBorder, colors.line, CircleShape)
                            else -> Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = date.day.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color =
                    when {
                        selected -> colors.onAccent
                        enabled -> colors.ink
                        else -> colors.sec
                    },
            )
            if (hasEntries && !selected) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = VytaSpacing.Xs)
                        .size(DotSize)
                        .clip(CircleShape)
                        .background(colors.sec),
                )
            }
        }
    }
}

@Composable
private fun MealChoice(state: CopyToUiState, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Text(
            text = stringResource(R.string.copy_into_meal),
            style = MaterialTheme.typography.titleSmall,
            color = VytaTheme.colors.ink,
        )
        VytaRadioGrid(
            count = state.slots.size,
            label = stringResource(R.string.copy_into_meal),
            labels = state.slots.map { it.name },
        ) { index, chipModifier ->
            val slot = state.slots[index]
            VytaRadioChip(
                text = slot.name,
                selected = slot.key == state.targetSlot,
                onClick = { onPick(slot.key) },
                modifier = chipModifier.testTag(CopyTags.slot(slot.key)),
            )
        }
    }
}

@Composable
private fun NoteLine(note: CopyNote) {
    val months = stringArrayResource(R.array.diary_months_genitive)
    val text =
        when (note) {
            is CopyNote.Empty -> {
                stringResource(R.string.copy_note_empty, note.date.day, months[note.date.month.ordinal])
            }

            is CopyNote.Existing -> {
                stringResource(
                    R.string.copy_note_existing,
                    note.date.day,
                    months[note.date.month.ordinal],
                    NumberFormat.integer(note.existingKcal),
                    NumberFormat.integer(note.totalKcal),
                )
            }
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(
                    MaterialTheme.shapes.medium,
                ).background(VytaTheme.colors.surf2)
                .padding(VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_info),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(VytaSpacing.L),
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.ink)
    }
}

@Composable
private fun ctaText(state: CopyToUiState): String {
    val months = stringArrayResource(R.array.diary_months_genitive)
    val date = "${state.target.day} ${months[state.target.month.ordinal]}"
    val kcal = NumberFormat.integer(state.sourceKcal)
    return if (state.isDay) {
        stringResource(R.string.copy_cta_day, date, kcal)
    } else {
        stringResource(R.string.copy_cta_meal, date, kcal)
    }
}

@Suppress("MagicNumber") // sample data of the previews
private fun previewState(day: Boolean, existing: Boolean, selfDay: Boolean = false): CopyToUiState {
    val target =
        LocalDate(
            2026,
            11,
            if (selfDay) {
                29
            } else if (existing) {
                28
            } else {
                30
            },
        )
    val sourceKcal = if (day) 2090 else 420
    val slots =
        listOf(
            MealSlot("breakfast", "Завтрак", 0, 480, false),
            MealSlot("lunch", "Обед", 1, 780, false),
            MealSlot("dinner", "Ужин", 2, 1140, false),
            MealSlot("snack", "Перекус", 3, 960, false),
        )
    return CopyToUiState(
        args = CopyToArgs(LocalDate(2026, 11, 29), if (day) null else "breakfast"),
        sourceMealName = if (day) null else "Завтрак",
        sourceKcal = sourceKcal,
        sourceCount = if (day) 4 else 3,
        target = target,
        month = LocalDate(2026, 11, 1),
        today = LocalDate(2026, 11, 29),
        daysWithEntries = (16..29).map { LocalDate(2026, 11, it) }.toSet(),
        slots = if (day) emptyList() else slots,
        targetSlot = "breakfast",
        note = if (existing) CopyNote.Existing(target, 1980, 1980 + sourceKcal) else CopyNote.Empty(target),
    )
}

@PhoneThemePreviews
@Composable
private fun CopyDayPreview() = VytaPreviewSurface { CopyToContent(previewState(day = true, existing = false), {}) }

@PhoneThemePreviews
@Composable
private fun CopyMealExistingPreview() =
    VytaPreviewSurface {
        CopyToContent(previewState(day = false, existing = true), {})
    }

/** The copied day is the chosen one: its cell is dimmed and the button is disabled. */
@PhoneThemePreviews
@Composable
private fun CopyDayOntoItselfPreview() =
    VytaPreviewSurface { CopyToContent(previewState(day = true, existing = false, selfDay = true), {}) }

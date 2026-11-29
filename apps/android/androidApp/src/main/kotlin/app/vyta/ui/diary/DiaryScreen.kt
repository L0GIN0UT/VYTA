package app.vyta.ui.diary

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiaryEffect
import app.vyta.shared.presentation.diary.DiaryEvent
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.shared.presentation.diary.DiaryUndo
import app.vyta.shared.presentation.diary.DiaryViewModel
import app.vyta.ui.components.VytaDock
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.ComingSoonFeature
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/** The diary tab: state from the ViewModel, navigation through [navigator]. */
@Composable
fun DiaryScreen(
    navigator: VytaNavigator,
    modifier: Modifier = Modifier,
    viewModel: DiaryViewModel = koinViewModel(),
    clock: AppClock = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    SnackbarEffects(viewModel.effects, snackbar) { effect ->
        effect.toSpec(resources) { viewModel.onEvent(DiaryEvent.Undo(it)) }
    }
    val date = state.date
    // The meal of this time of day is decided when the user taps, not when the screen was composed.
    val navigation =
        remember(navigator, date, clock) {
            val slotNow = { DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay()) }
            DiaryNavigation(
                onSearch = { navigator.openSearch(date, null) },
                onScan = { navigator.openComingSoon(ComingSoonFeature.SCANNER, date, slotNow()) },
                onPhoto = { navigator.openComingSoon(ComingSoonFeature.PHOTO, date, slotNow()) },
                onWeight = { navigator.openComingSoon(ComingSoonFeature.WEIGHT) },
                onEditMeal = { navigator.openMealEdit(date, it) },
                onAddToMeal = { navigator.openSearch(date, it) },
                onAddNow = { navigator.openSearch(date, slotNow()) },
            )
        }
    DiaryContent(state, snackbar, viewModel::onEvent, navigation, modifier)
}

/** The diary without a ViewModel: everything it shows comes from [state]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryContent(
    state: DiaryUiState,
    snackbarHost: SnackbarHostState,
    onEvent: (DiaryEvent) -> Unit,
    navigation: DiaryNavigation,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showCalendar by rememberSaveable { mutableStateOf(false) }
    // The hero is item 1; once it is off screen a slim summary takes its place.
    val summaryHidden by remember { derivedStateOf { listState.firstVisibleItemIndex >= SUMMARY_ITEM_COUNT } }
    val day = state.day
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).testTag(DiaryTags.SCREEN),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SyncStrip(
                banner = state.banner,
                syncKnown = state.syncKnown,
                onSend = { onEvent(DiaryEvent.SendNow) },
                onRetry = { onEvent(DiaryEvent.RetryFailed) },
                modifier = Modifier.padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
            )
            Box(modifier = Modifier.weight(1f)) {
                DiaryList(state, day, listState, onEvent, navigation, onCalendar = { showCalendar = true })
                CompactSummaryHost(visible = summaryHidden && day != null) {
                    if (day != null) {
                        CompactSummary(
                            day = day,
                            state = state,
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        )
                    }
                }
            }
            VytaDock(onScan = navigation.onScan, onPhoto = navigation.onPhoto, onSearch = navigation.onSearch)
        }
        VytaSnackbarHost(
            state = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomObstruction.current.height),
        )
    }
    if (showCalendar) {
        CalendarDialog(
            selected = state.date,
            latest = state.today,
            onPick = {
                showCalendar = false
                onEvent(DiaryEvent.PickDate(it))
            },
            onDismiss = { showCalendar = false },
        )
    }
}

/** Header and hero are the first two items of the list. */
private const val SUMMARY_ITEM_COUNT = 2

@Composable
private fun DiaryList(
    state: DiaryUiState,
    day: DiaryDayView?,
    listState: LazyListState,
    onEvent: (DiaryEvent) -> Unit,
    navigation: DiaryNavigation,
    onCalendar: () -> Unit,
) {
    val mealActions =
        MealActions(
            onEdit = navigation.onEditMeal,
            onAdd = navigation.onAddToMeal,
            onRepeat = { onEvent(DiaryEvent.RepeatYesterday(it)) },
            onDraft = navigation.onPhoto,
        )
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag(DiaryTags.FEED),
        contentPadding = PaddingValues(vertical = VytaSpacing.S),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        item(key = "header") {
            DiaryHeader(
                state = state,
                onPrevious = { onEvent(DiaryEvent.PreviousDay) },
                onNext = { onEvent(DiaryEvent.NextDay) },
                onCalendar = onCalendar,
                onToday = { onEvent(DiaryEvent.GoToToday) },
            )
        }
        if (day == null) item(key = "skeleton") { Inset { SummarySkeleton() } }
        if (day != null) {
            item(key = "summary") { Inset { SummaryCard(day, state.showDetails) } }
            if (day.weekAverage != null) item(key = "week") { Inset { WeekCard(day) } }
            items(day.meals, key = { "meal-${it.slotKey}" }) { Inset { MealSection(it, day.isToday, mealActions) } }
            item(key = "water") { Inset { WaterCard(day, onAdd = { onEvent(DiaryEvent.AddWater) }) } }
            item(key = "weight") { Inset { WeightCard(onRecord = navigation.onWeight) } }
            day.proteinLeftG?.takeIf { it >= DiaryDayView.MIN_PROTEIN_LEFT_G }?.let { left ->
                item(key = "insight") { Inset { ProteinInsight(left, onAdd = navigation.onAddNow) } }
            }
        }
    }
}

/** Material date picker; days after [latest] (tomorrow at most) are not selectable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarDialog(
    selected: LocalDate,
    latest: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val limit =
        latest.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() +
            DiaryUiState.MAX_DAYS_AHEAD * MILLIS_PER_DAY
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
                        onPick(
                            Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date,
                        )
                    }
                },
            )
        },
        dismissButton = { VytaTextButton(text = stringResource(R.string.action_cancel), onClick = onDismiss) },
    ) {
        DatePicker(state = pickerState)
    }
}

private const val MILLIS_PER_DAY = 86_400_000L

/** The screen's horizontal inset for list items; the header and the compact summary lay out their own. */
@Composable
private fun Inset(content: @Composable () -> Unit) {
    Box(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) { content() }
}

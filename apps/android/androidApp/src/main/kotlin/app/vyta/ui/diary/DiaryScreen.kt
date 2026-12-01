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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.vyta.R
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.diary.DayCompletion
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.NextMealSlot
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiaryEffect
import app.vyta.shared.presentation.diary.DiaryEvent
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.shared.presentation.diary.DiaryUndo
import app.vyta.shared.presentation.diary.DiaryViewModel
import app.vyta.shared.presentation.progress.ProgressViewModel
import app.vyta.ui.components.AddFabClearance
import app.vyta.ui.components.DOCK_FAB_FONT_SCALE
import app.vyta.ui.components.NormCardContext
import app.vyta.ui.components.NormSuggestionCard
import app.vyta.ui.components.VytaAddFab
import app.vyta.ui.components.VytaDock
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.ComingSoonFeature
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.progress.WeighInOutcomeEffects
import app.vyta.ui.progress.rememberNormBinding
import app.vyta.ui.settings.EditGoalRoute
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.delay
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
    val norm = rememberNormBinding(snackbar)
    // The progress view model only takes back a deleted weigh-in here (the sheet opens from the weight card).
    WeighInOutcomeEffects(koinViewModel<ProgressViewModel>(), snackbar, onShowWeighIn = {})
    val date = state.date
    val day = state.day
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val minuteOfDay by produceState(clock.minuteOfDay(), clock, lifecycle) {
        // Ticks only while the screen is visible, so the evening parts (close-day row, protein hint) appear at 18:00
        // without any other recomposition and nothing runs in the background.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = clock.minuteOfDay()
                delay(MINUTE_TICK_MILLIS)
            }
        }
    }
    // The meal is decided when the user taps, from what the day holds then: the next empty one by time.
    val navigation =
        remember(navigator, date, day, clock, state.weight) {
            DiaryNavigation(
                onSearch = { navigator.openSearch(date, null) },
                onScan = { navigator.openScanner(date, nextMeal(day, clock)) },
                onPhoto = { navigator.openComingSoon(ComingSoonFeature.PHOTO, date, nextMeal(day, clock)) },
                onWeight = { navigator.openWeighIn(null, edit = state.weight != null) },
                onEditMeal = { navigator.openMealEdit(date, it) },
                onAddToMeal = { navigator.openSearch(date, it) },
                onCopyDay = { navigator.openCopyTo(date, null) },
            )
        }
    val normSlot =
        DiaryNormSlot(
            proposal = norm.state.diaryProposal(viewingToday = state.date == state.today),
            accepting = norm.state.accepting,
            onEvent = norm.onEvent,
            onEditGoal = { navigator.open(EditGoalRoute) },
        )
    DiaryContent(state, snackbar, viewModel::onEvent, navigation, modifier, minuteOfDay, normSlot)
}

private const val MINUTE_TICK_MILLIS = 30_000L

private fun nextMeal(day: DiaryDayView?, clock: AppClock): String =
    if (day == null) {
        DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay())
    } else {
        NextMealSlot.forDay(day, clock.minuteOfDay())
    }

private const val MIDDAY_MINUTE = 12 * 60

/** The diary without a ViewModel: everything it shows comes from [state]; [minuteOfDay] decides evening-only parts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryContent(
    state: DiaryUiState,
    snackbarHost: SnackbarHostState,
    onEvent: (DiaryEvent) -> Unit,
    navigation: DiaryNavigation,
    modifier: Modifier = Modifier,
    minuteOfDay: Int = MIDDAY_MINUTE,
    norm: DiaryNormSlot = DiaryNormSlot.None,
) {
    val listState = rememberLazyListState()
    var fabOpen by rememberSaveable { mutableStateOf(false) }
    val useFab = LocalDensity.current.fontScale >= DOCK_FAB_FONT_SCALE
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
                onRetry = { onEvent(DiaryEvent.RetryFailed) },
                modifier = Modifier.padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.S),
            )
            Box(modifier = Modifier.weight(1f)) {
                val openCalendar = { showCalendar = true }
                DiaryList(
                    state,
                    day,
                    listState,
                    onEvent,
                    navigation,
                    minuteOfDay,
                    useFab,
                    norm,
                    onCalendar = openCalendar,
                )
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
            if (!useFab) VytaDock(onScan = navigation.onScan, onSearch = navigation.onSearch)
        }
        if (useFab) {
            VytaAddFab(
                expanded = fabOpen,
                onToggle = { fabOpen = !fabOpen },
                onScan = {
                    fabOpen = false
                    navigation.onScan()
                },
                onSearch = {
                    fabOpen = false
                    navigation.onSearch()
                },
                modifier = Modifier.testTag(DiaryTags.ADD_FAB),
            )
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
    minuteOfDay: Int,
    floatingAdd: Boolean,
    norm: DiaryNormSlot,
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
        contentPadding =
            PaddingValues(
                top = VytaSpacing.S,
                bottom = VytaSpacing.S + if (floatingAdd) AddFabClearance else 0.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        item(key = "header") {
            DiaryHeader(
                state = state,
                menu =
                    DiaryMenuActions(
                        closed = day?.completed == true,
                        // Needs a confirmed entry; the inline row is evening or all-filled only.
                        canToggle = day != null && DayCompletion.menuToggleOffered(day),
                        onCopyDay = navigation.onCopyDay,
                        onToggleClosed = {
                            onEvent(if (day?.completed == true) DiaryEvent.ReopenDay else DiaryEvent.CloseDay)
                        },
                    ),
                onPrevious = { onEvent(DiaryEvent.PreviousDay) },
                onNext = { onEvent(DiaryEvent.NextDay) },
                onCalendar = onCalendar,
                onToday = { onEvent(DiaryEvent.GoToToday) },
            )
        }
        if (day == null) item(key = "skeleton") { Inset { SummarySkeleton() } }
        if (day != null) {
            item(key = "summary") { Inset { SummaryCard(day, state.showDetails, minuteOfDay) } }
            norm.proposal?.let { proposal ->
                item(key = "norm") {
                    Inset {
                        NormSuggestionCard(
                            card = proposal,
                            context = NormCardContext.DIARY,
                            accepting = norm.accepting,
                            onEvent = norm.onEvent,
                            onEditGoal = norm.onEditGoal,
                            modifier = Modifier.testTag(DiaryTags.NORM),
                        )
                    }
                }
            }
            if (day.isPast && day.completed && day.weekAverage != null) item(key = "week") { Inset { WeekCard(day) } }
            items(day.meals, key = { "meal-${it.slotKey}" }) { Inset { MealSection(it, !day.isPast, mealActions) } }
            if (day.completed) {
                item(key = "closed") {
                    Inset { ClosedDayRow(day.eaten.kcalRounded, onReopen = { onEvent(DiaryEvent.ReopenDay) }) }
                }
            } else if (DayCompletion.closeOffered(day, minuteOfDay)) {
                item(key = "close") { Inset { CloseDayRow(onClose = { onEvent(DiaryEvent.CloseDay) }) } }
            }
            // Water and weight are about today; a past day is read, not logged.
            if (!day.isPast) {
                item(key = "water") { Inset { WaterCard(day, onAdd = { onEvent(DiaryEvent.AddWater) }) } }
                item(key = "weight") { Inset { WeightCard(state.weight, onRecord = navigation.onWeight) } }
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

@file:Suppress("TooManyFunctions") // small composables of one screen, kept together

package app.vyta.ui.diary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.diary.DayCompletion
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.DraftPhase
import app.vyta.shared.diary.MealView
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiarySyncBanner
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.ui.components.FitRow
import app.vyta.ui.components.FitRowMode
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaDayProgress
import app.vyta.ui.components.VytaDraftItem
import app.vyta.ui.components.VytaDraftMealCard
import app.vyta.ui.components.VytaDraftState
import app.vyta.ui.components.VytaEmptyMealCard
import app.vyta.ui.components.VytaMacro
import app.vyta.ui.components.VytaMacroRow
import app.vyta.ui.components.VytaMealCard
import app.vyta.ui.components.VytaMealLine
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPendingMeal
import app.vyta.ui.components.VytaRepeatAction
import app.vyta.ui.components.macroDescription
import app.vyta.ui.components.spokenKcalGenitive
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlin.reflect.KClass

/** Test tags of the diary; tests find nodes by these, never by Russian copy. */
object DiaryTags {
    const val SCREEN = "diary_screen"
    const val FEED = "diary_list"
    const val BANNER = "diary_banner"
    const val BANNER_ACTION = "diary_banner_action"
    const val COMPACT = "diary_compact_header"
    const val PREVIOUS = "diary_previous_day"
    const val NEXT = "diary_next_day"
    const val TITLE = "diary_title"
    const val WATER_ADD = "diary_water_add"
    const val WATER_VALUE = "diary_water_value"
    const val WEIGHT = "diary_weight"
    const val WEIGHT_LOGGED = "diary_weight_logged"
    const val NORM = "diary_norm"
    const val CLOSE_DAY = "diary_close_day"
    const val CLOSED_DAY = "diary_closed_day"
    const val REOPEN_DAY = "diary_reopen_day"
    const val MENU = "diary_menu"
    const val MENU_COPY_DAY = "diary_menu_copy_day"
    const val MENU_TOGGLE_DAY = "diary_menu_toggle_day"
    const val ADD_FAB = "diary_add_fab"
    const val PROTEIN_HINT = "diary_protein_hint"
    const val WEEK_CARD = "diary_week_card"
    const val TODAY = "diary_today"
    const val DETAILS = "diary_details"

    fun meal(slotKey: String) = "diary_meal_$slotKey"

    fun repeat(slotKey: String) = "diary_repeat_$slotKey"

    fun add(slotKey: String) = "diary_add_$slotKey"
}

private val IconSize = 22.dp
private val HeroPaddingVertical = 16.dp
private val HeroPaddingHorizontal = VytaSpacing.Xl
private val CardGap = VytaSpacing.S

@Composable
internal fun SyncStrip(
    banner: DiarySyncBanner,
    syncKnown: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tagged = modifier.testTag(DiaryTags.BANNER)
    // The kind seen before this one. "Failed" is shouted (assertive) only when it appears while the user is looking
    // (a transition from another kind); a strip that is already there when the screen opens is announced politely.
    val previous = remember { mutableStateOf<KClass<*>?>(null) }
    val assertive = banner is DiarySyncBanner.Failed && previous.value != null && previous.value != banner::class
    // Only a real sync status counts as "what was there before": the placeholder shown while the first status is
    // still on its way must not turn an already existing Failed strip into a "new" one.
    SideEffect { if (syncKnown) previous.value = banner::class }
    // Keyed by kind: a new kind is a new node, so its live region announces it once; a changed count does not.
    key(banner::class) { SyncStripContent(banner, onRetry, tagged, assertive) }
}

@Composable
private fun SyncStripContent(
    banner: DiarySyncBanner,
    onRetry: () -> Unit,
    tagged: Modifier,
    assertive: Boolean,
) {
    when (banner) {
        DiarySyncBanner.None -> {
            // No strip: everything is sent and the network is up.
        }

        DiarySyncBanner.Offline -> {
            VytaBanner(
                text = stringResource(R.string.sync_banner_offline),
                modifier = tagged,
                icon = R.drawable.ic_ph_wifi_slash,
            )
        }

        // Waiting changes are not worth a strip: they go out by themselves, only a failure needs the user.
        is DiarySyncBanner.Unsent -> {
            Unit
        }

        is DiarySyncBanner.Failed -> {
            VytaBanner(
                text = failedText(banner.count),
                modifier = tagged,
                action = VytaBannerAction(stringResource(R.string.sync_retry), onRetry),
                tone = VytaBannerTone.Error,
                assertive = assertive,
            )
        }
    }
}

/** The day-level actions behind the "⋮" button: [closed] says which way the completion entry toggles. */
internal class DiaryMenuActions(
    val closed: Boolean,
    val canToggle: Boolean,
    val onCopyDay: () -> Unit,
    val onToggleClosed: () -> Unit,
)

@Composable
internal fun DiaryHeader(
    state: DiaryUiState,
    menu: DiaryMenuActions,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCalendar: () -> Unit,
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controls: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.Top) {
            IconAction(R.drawable.ic_ph_caret_left, R.string.diary_prev_day, onPrevious, DiaryTags.PREVIOUS)
            // Disabled rather than hidden, so the controls never move when the user reaches the limit.
            IconAction(
                R.drawable.ic_ph_caret_right,
                R.string.diary_next_day,
                onNext,
                DiaryTags.NEXT,
                enabled = state.canGoForward,
            )
            DayMenu(menu)
        }
    }
    // The title row is as high as the icons (48 dp) and the title is centred in it, so on every day the title and
    // the icons share one line; the weekday and "К сегодня" hang below. Tapping the title opens the calendar.
    val title: @Composable () -> Unit = {
        Row(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Control)
                    .clickable(
                        onClickLabel = stringResource(R.string.diary_open_calendar),
                        role = Role.Button,
                        onClick = onCalendar,
                    ).semantics { heading() }
                    .testTag(DiaryTags.TITLE),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = dayTitle(state),
                // A long date ("30 ноября 2026") shrinks to 20 sp before it wraps, and wraps to two lines at most.
                style = MaterialTheme.typography.headlineLarge.copy(lineHeight = TitleLineHeight),
                color = VytaTheme.colors.ink,
                maxLines = 2,
                autoSize = TextAutoSize.StepBased(minFontSize = TitleMinSize, maxFontSize = TitleMaxSize),
                modifier = Modifier.weight(1f, fill = false),
            )
            // The calendar cue: the date is a button.
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_down),
                contentDescription = null,
                tint = VytaTheme.colors.sec,
                modifier = Modifier.size(TitleCaretSize),
            )
        }
    }
    Column(modifier = modifier.fillMaxWidth().padding(start = VytaSpacing.Xl, end = VytaSpacing.S)) {
        FitRow(
            modifier = Modifier.fillMaxWidth(),
            mode = FitRowMode.LeadingFill,
            horizontalGap = 0.dp,
            verticalGap = 0.dp,
            minLeadingWidth = MinTitleWidth,
            verticalAlignment = Alignment.Top,
        ) {
            title()
            controls()
        }
        // The weekday spans the full width under the title row, whatever the controls take.
        Text(
            text = daySubtitle(state),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
        )
        if (state.daysFromToday != 0) TodayAction(onToday, Modifier.offset(x = -VytaSpacing.M))
    }
}

/** "⋮": copy the day, close or reopen it. */
@Composable
private fun DayMenu(menu: DiaryMenuActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_ph_dots_three_vertical, R.string.diary_menu_open, { open = true }, DiaryTags.MENU)
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.semantics { contentDescription = "" },
        ) {
            DayMenuItem(R.drawable.ic_ph_copy, R.string.diary_menu_copy_day, DiaryTags.MENU_COPY_DAY) {
                open = false
                menu.onCopyDay()
            }
            if (menu.canToggle) {
                DayMenuItem(
                    R.drawable.ic_ph_check_circle,
                    if (menu.closed) R.string.diary_reopen_day else R.string.diary_close_day,
                    DiaryTags.MENU_TOGGLE_DAY,
                ) {
                    open = false
                    menu.onToggleClosed()
                }
            }
        }
    }
}

@Composable
private fun DayMenuItem(
    icon: Int,
    label: Int,
    tag: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label), style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = {
            Icon(painterResource(icon), contentDescription = null, tint = VytaTheme.colors.sec)
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = VytaSpacing.MinTouchTarget).testTag(tag),
    )
}

private val MinTitleWidth = 150.dp
private val TitleCaretSize = 12.dp
private val TitleMinSize = 20.sp
private val TitleMaxSize = 26.sp
private val TitleLineHeight = 1.15.em

@Composable
private fun TodayAction(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .clickable(
                    onClickLabel = stringResource(R.string.diary_today_description),
                    role = Role.Button,
                    onClick = onClick,
                ).padding(horizontal = VytaSpacing.M)
                .testTag(DiaryTags.TODAY),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.diary_title_today),
            style = MaterialTheme.typography.labelMedium,
            color = VytaTheme.colors.accentText,
        )
    }
}

@Composable
private fun IconAction(
    icon: Int,
    description: Int,
    onClick: () -> Unit,
    tag: String,
    enabled: Boolean = true,
) {
    val unavailable = stringResource(R.string.diary_next_day_unavailable)
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { if (!enabled) stateDescription = unavailable }
                .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(description),
            tint = VytaTheme.colors.ink.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
            modifier = Modifier.size(IconSize),
        )
    }
}

private const val DISABLED_ALPHA = 0.38f

/** The summary card: hero number with the day bar, and the macros when there is a plan. */
@Composable
internal fun SummaryCard(
    day: DiaryDayView,
    showDetails: Boolean,
    minuteOfDay: Int,
    modifier: Modifier = Modifier,
) {
    val pending = pendingMeals(day)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(VytaTheme.colors.surf)
                .padding(horizontal = HeroPaddingHorizontal, vertical = HeroPaddingVertical),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        VytaDayProgress(
            progress = day.progress,
            isToday = !day.isPast,
            pending = pending,
            remainingLabel =
                if (day.isToday) {
                    R.string.day_progress_remaining_label
                } else {
                    R.string.day_progress_remaining_label_tomorrow
                },
        )
        day.plan?.let { plan ->
            VytaMacroRow(
                listOf(
                    macro(
                        R.string.diary_macro_protein,
                        day.eaten.proteinRounded,
                        plan.proteinG,
                        hint = DayCompletion.proteinHint(day, minuteOfDay),
                    ),
                    macro(R.string.diary_macro_fat, day.eaten.fatRounded, plan.fatG),
                    macro(R.string.diary_macro_carbs, day.eaten.carbsRounded, plan.carbG),
                ),
            )
        }
        if (showDetails) DetailsLine(day.details, modifier = Modifier.testTag(DiaryTags.DETAILS))
    }
}

/** A calm placeholder of the hero while the day loads: same shape, no pulse, nothing that looks like data. */
@Composable
internal fun SummarySkeleton(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = SkeletonHeight)
                .clip(VytaShapes.CardLarge)
                .background(VytaTheme.colors.surf2)
                .clearAndSetSemantics {},
    )
}

private val SkeletonHeight = 200.dp

@Composable
private fun macro(
    label: Int,
    eaten: Int,
    plan: Int,
    hint: Int? = null,
): VytaMacro {
    val name = stringResource(label)
    val hintText = hint?.let { stringResource(R.string.diary_macro_protein_hint, it) }
    return VytaMacro(
        label = name,
        valueText = NumberFormat.integer(eaten),
        ofText = stringResource(R.string.diary_macro_of, NumberFormat.integer(plan)),
        fraction = if (plan > 0) eaten.toFloat() / plan else 0f,
        description = listOfNotNull(macroDescription(name, eaten, plan), hintText).joinToString(". "),
        hint = hintText,
    )
}

/** One entry per meal that is still being recognized, worded with the lowercase slot name ("обед считается…"). */
@Composable
private fun pendingMeals(day: DiaryDayView): List<VytaPendingMeal> {
    val meals = day.recognizing
    if (meals.isEmpty()) return emptyList()
    val names = meals.map { mealName(it).lowercase() }
    val joined = names.joinToString(stringResource(R.string.diary_join_and))
    val many = meals.size > 1
    return listOf(
        VytaPendingMeal(
            footer =
                stringResource(
                    if (many) R.string.diary_pending_footer_many else R.string.diary_pending_footer,
                    joined,
                ),
            spoken =
                stringResource(
                    if (many) R.string.diary_pending_spoken_many else R.string.diary_pending_spoken,
                    joined,
                ),
        ),
    )
}

/** Navigation out of a meal card; the diary screen maps them to the navigator. */
internal class MealActions(
    val onEdit: (slotKey: String) -> Unit,
    val onAdd: (slotKey: String) -> Unit,
    val onRepeat: (slotKey: String) -> Unit,
    val onDraft: () -> Unit,
)

/** The cards of one slot: confirmed meal, photo draft below it, or the quiet empty card. */
@Composable
internal fun MealSection(
    meal: MealView,
    isToday: Boolean,
    actions: MealActions,
) {
    val name = mealName(meal)
    Column(
        modifier = Modifier.testTag(DiaryTags.meal(meal.slotKey)),
        verticalArrangement = Arrangement.spacedBy(CardGap),
    ) {
        if (meal.items.isNotEmpty()) ConfirmedMeal(meal, name, actions)
        meal.draft?.let { DraftCard(meal, it.phase, name, actions) }
        if (meal.isEmpty) EmptyMeal(meal, name, isToday, actions)
    }
}

@Composable
private fun ConfirmedMeal(
    meal: MealView,
    name: String,
    actions: MealActions,
) {
    val edit = stringResource(R.string.diary_meal_edit)
    VytaMealCard(
        title = name,
        time = meal.firstMinute?.let(::clockText).orEmpty(),
        kcal = meal.kcal,
        kcalUnit = stringResource(R.string.diary_meal_kcal),
        lines = meal.items.map { itemLine(it) },
        description =
            stringResource(R.string.diary_meal_description, name, kcalSpoken(meal.kcal)),
        clickLabel = edit,
        onClick = { actions.onEdit(meal.slotKey) },
        addDescription = stringResource(R.string.diary_meal_add_description, name),
        onAdd = { actions.onAdd(meal.slotKey) },
        modifier = Modifier.testTag(DiaryTags.add(meal.slotKey)),
    )
}

@Composable
private fun DraftCard(
    meal: MealView,
    phase: DraftPhase,
    name: String,
    actions: MealActions,
) {
    val draft = checkNotNull(meal.draft)
    val time = meal.firstMinute?.let(::clockText).orEmpty()
    val state =
        when (phase) {
            DraftPhase.RECOGNIZING -> {
                VytaDraftState.Processing(
                    status = stringResource(R.string.diary_draft_processing),
                    hint = stringResource(R.string.diary_draft_hint),
                    // Nothing can be cancelled until the photo feature exists: the action is not shown.
                    onCancel = null,
                )
            }

            DraftPhase.READY -> {
                VytaDraftState.Ready(
                    summary = draftSummary(draft.kcal),
                    summarySpoken = draftSpoken(draft.kcal),
                    actionLabel = stringResource(R.string.diary_draft_review),
                    items = draft.items.map { draftItem(it) },
                    onReview = actions.onDraft,
                )
            }
        }
    VytaDraftMealCard(title = name, time = time, state = state)
}

@Composable
private fun draftSummary(kcal: Int): String =
    if (kcal > 0) {
        stringResource(R.string.diary_draft_summary, NumberFormat.integer(kcal))
    } else {
        stringResource(R.string.diary_draft_summary_unknown)
    }

@Composable
private fun draftSpoken(kcal: Int): String =
    if (kcal > 0) {
        stringResource(R.string.diary_draft_summary_spoken, spokenKcalGenitive(kcal))
    } else {
        stringResource(R.string.diary_draft_summary_unknown)
    }

@Composable
private fun draftItem(item: DiaryItem): VytaDraftItem {
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    val text = stringResource(R.string.diary_draft_item, name, amountText(item.quantity.grams))
    return VytaDraftItem(text = text, spokenText = text.replace("~", ""))
}

@Composable
private fun EmptyMeal(
    meal: MealView,
    name: String,
    isToday: Boolean,
    actions: MealActions,
) {
    val hint = if (isToday) yesterdayHint(meal) else null
    val repeat =
        hint?.let {
            VytaRepeatAction(
                label = stringResource(R.string.diary_meal_repeat),
                description = stringResource(R.string.diary_meal_repeat_description, name),
                onClick = { actions.onRepeat(meal.slotKey) },
            )
        }
    VytaEmptyMealCard(
        title = name,
        hint = hint,
        actionLabel = stringResource(R.string.diary_meal_add),
        actionDescription = stringResource(R.string.diary_meal_add_description, name),
        onAdd = { actions.onAdd(meal.slotKey) },
        repeat = repeat,
        modifier = Modifier.testTag(DiaryTags.add(meal.slotKey)),
    )
}

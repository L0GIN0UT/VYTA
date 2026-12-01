package app.vyta.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MINUTES_PER_HOUR = 60
private const val HOURS_PER_DAY = 24
private const val MINUTE_STEP = 5
private const val VISIBLE_ROWS = 3
private val WheelRowHeight = 48.dp
private val WheelWidth = 88.dp

object ReminderTimeTags {
    const val SHEET = "reminder_time_sheet"
    const val HOURS = "reminder_time_hours"
    const val MINUTES = "reminder_time_minutes"
    const val SAVE = "reminder_time_save"

    fun preset(minuteOfDay: Int) = "reminder_time_preset_$minuteOfDay"
}

/** Pure rules of the time sheet, kept apart so they are tested without a UI. */
object ReminderTime {
    /** Minutes the wheel offers: 0, 5 … 55. */
    val minuteValues: List<Int> = (0 until MINUTES_PER_HOUR step MINUTE_STEP).toList()
    val hourValues: List<Int> = (0 until HOURS_PER_DAY).toList()

    /** An old value off the 5-minute grid ("7:33") opens on the nearest step; 58 goes to 55, not to the next hour. */
    fun snap(minuteOfDay: Int): Int {
        val hour = (minuteOfDay / MINUTES_PER_HOUR).coerceIn(0, HOURS_PER_DAY - 1)
        val minute = minuteOfDay % MINUTES_PER_HOUR
        val stepped =
            ((minute + MINUTE_STEP / 2) / MINUTE_STEP * MINUTE_STEP).coerceAtMost(MINUTES_PER_HOUR - MINUTE_STEP)
        return hour * MINUTES_PER_HOUR + stepped
    }

    /** How many times a wheel repeats its values: far more than anyone scrolls, small enough to stay cheap. */
    const val WHEEL_LAPS = 1_000

    /** The index of [valueIndex] in the middle lap, where an endless wheel opens. */
    fun middleIndex(size: Int, valueIndex: Int): Int = size * (WHEEL_LAPS / 2) + valueIndex

    /** The index showing [valueIndex] closest to [current]: the wheel turns the short way round (23 → 0 is one row). */
    fun nearestIndex(
        current: Int,
        size: Int,
        valueIndex: Int,
    ): Int {
        val lapStart = current - current.mod(size)
        return listOf(lapStart - size, lapStart, lapStart + size)
            .map { it + valueIndex }
            .minBy { abs(it - current) }
    }

    /** Quick picks around the time the sheet opened with: the hour before, the hour itself and the hour after. */
    fun presets(openedAt: Int): List<Int> {
        val hour = openedAt / MINUTES_PER_HOUR
        return listOf(hour - 1, hour, hour + 1).map { ((it + HOURS_PER_DAY) % HOURS_PER_DAY) * MINUTES_PER_HOUR }
    }
}

/**
 * Picks the time of one reminder: two snapping wheels (hours, minutes in steps of 5), three quick picks and one
 * button that says what it saves («Сохранить — в 8:30»). Replaces the system clock dialog, which neither looked like
 * the app nor said what the tap would do.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReminderTimeSheet(
    title: String,
    initialMinuteOfDay: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val opened = remember(initialMinuteOfDay) { ReminderTime.snap(initialMinuteOfDay) }
    var hour by rememberSaveable { mutableIntStateOf(opened / MINUTES_PER_HOUR) }
    var minute by rememberSaveable { mutableIntStateOf(opened % MINUTES_PER_HOUR) }
    val chosen = hour * MINUTES_PER_HOUR + minute
    val colors = VytaTheme.colors
    VytaBottomSheet(onDismiss = onDismiss, modifier = Modifier.testTag(ReminderTimeTags.SHEET)) { dismiss ->
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Wheel(
                    values = ReminderTime.hourValues,
                    selected = hour,
                    onSelected = { hour = it },
                    text = { it.toString() },
                    description = stringResource(R.string.reminder_time_hours),
                    modifier = Modifier.testTag(ReminderTimeTags.HOURS),
                )
                Text(
                    text = ":",
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.ink,
                    modifier = Modifier.padding(horizontal = VytaSpacing.S),
                )
                Wheel(
                    values = ReminderTime.minuteValues,
                    selected = minute,
                    onSelected = { minute = it },
                    text = { it.toString().padStart(2, '0') },
                    description = stringResource(R.string.reminder_time_minutes),
                    modifier = Modifier.testTag(ReminderTimeTags.MINUTES),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                ReminderTime.presets(opened).forEach { preset ->
                    PresetChip(
                        text = timeText(preset),
                        selected = preset == chosen,
                        onClick = {
                            hour = preset / MINUTES_PER_HOUR
                            minute = preset % MINUTES_PER_HOUR
                        },
                        modifier = Modifier.testTag(ReminderTimeTags.preset(preset)),
                    )
                }
            }
            VytaPrimaryButton(
                text = stringResource(R.string.reminder_time_save, timeText(chosen)),
                onClick = { dismiss { onSave(chosen) } },
                modifier = Modifier.fillMaxWidth().testTag(ReminderTimeTags.SAVE),
            )
        }
    }
}

@Composable
private fun PresetChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Chip)
                .background(if (selected) colors.accentSoft else colors.surf)
                .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.line, VytaShapes.Chip)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = VytaSpacing.L),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = colors.ink)
    }
}

/**
 * One snapping wheel: three rows visible, the middle one is the value. It follows the finger and settles on a row;
 * a change from outside (a quick pick) scrolls it there. For TalkBack it is one control with "раньше/позже" actions.
 */
@Composable
private fun Wheel(
    values: List<Int>,
    selected: Int,
    onSelected: (Int) -> Unit,
    text: (Int) -> String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val size = values.size
    val selectedIndex = values.indexOf(selected).coerceAtLeast(0)
    // Endless: the list repeats the values many times and opens in the middle, so 23 is followed by 0 and 55 by 00.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = ReminderTime.middleIndex(size, selectedIndex))
    val centred by remember { derivedStateOf { state.centredIndex() } }
    // The value is taken when the wheel comes to rest, not on every row passed by a fling.
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to state.centredIndex() }
            .filter { (moving, _) -> !moving }
            .distinctUntilChanged()
            .collect { (_, index) -> onSelected(values[index.mod(size)]) }
    }
    // A change from outside (a quick pick, TalkBack) turns the wheel the short way round to that value.
    LaunchedEffect(selectedIndex) {
        val current = state.centredIndex()
        if (!state.isScrollInProgress && current.mod(size) != selectedIndex) {
            val target = ReminderTime.nearestIndex(current, size, selectedIndex)
            if (reduceMotion) state.scrollToItem(target) else state.animateScrollToItem(target)
        }
    }
    val earlier = stringResource(R.string.reminder_time_earlier)
    val later = stringResource(R.string.reminder_time_later)
    val step: (Int) -> Boolean = { delta ->
        onSelected(values[(selectedIndex + delta).mod(size)])
        true
    }
    Box(
        modifier =
            modifier
                .width(WheelWidth)
                .height(WheelRowHeight * VISIBLE_ROWS)
                .semantics(mergeDescendants = false) {
                    contentDescription = description
                    stateDescription = text(selected)
                    // TalkBack swipe up/down adjusts it like a slider; the actions are there for switch access.
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(selectedIndex.toFloat(), 0f..(size - 1).toFloat(), steps = size - 2)
                    setProgress { target ->
                        onSelected(values[target.roundToInt().coerceIn(0, size - 1)])
                        true
                    }
                    customActions =
                        listOf(
                            CustomAccessibilityAction(earlier) { step(-1) },
                            CustomAccessibilityAction(later) { step(1) },
                        )
                },
        contentAlignment = Alignment.Center,
    ) {
        // The band behind the middle row marks the chosen value.
        Box(
            Modifier
                .fillMaxWidth()
                .height(WheelRowHeight)
                .clip(VytaShapes.Control)
                .background(colors.accentSoft),
        )
        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(lazyListState = state),
            contentPadding = PaddingValues(vertical = WheelRowHeight),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
        ) {
            items(size * ReminderTime.WHEEL_LAPS) { index ->
                val value = values[index.mod(size)]
                val isCentre = index == centred
                Box(Modifier.height(WheelRowHeight).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = text(value),
                        style =
                            MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = if (isCentre) FontWeight.ExtraBold else FontWeight.Normal,
                            ),
                        color = if (isCentre) colors.ink else colors.sec,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** The row whose centre is closest to the middle of the wheel. */
private fun LazyListState.centredIndex(): Int {
    val info = layoutInfo
    val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - middle) }?.index ?: firstVisibleItemIndex
}

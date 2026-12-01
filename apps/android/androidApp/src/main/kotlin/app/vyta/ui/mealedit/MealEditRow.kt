@file:Suppress("TooManyFunctions") // small composables of one row, kept together

package app.vyta.ui.mealedit

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.MealEditItem
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.diary.HouseholdText
import app.vyta.ui.diary.amountText
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CardPadding = 16.dp
private val IconSize = 22.dp
private val SwipeLabelWidth = 120.dp
private val MenuWidth = 240.dp
private const val STACK_FONT_SCALE = 2f
private const val TYPING_LIMIT = 1_000_000.0
private const val SWIPE_RESET_MILLIS = 1_500L

/**
 * One item of the meal: name, calories, the stepper and a "⋮" menu. Swiping to the left deletes it (with the undo
 * snackbar); for TalkBack the move and delete actions are on the name block and in the menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MealEditRowCard(
    index: Int,
    row: MealEditItem,
    onEvent: (MealEditEvent) -> Unit,
) {
    val id = row.item.entryId
    val swipe =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { target ->
                (target == SwipeToDismissBoxValue.EndToStart).also { if (it) onEvent(MealEditEvent.Delete(id)) }
            },
        )
    // A delete that failed leaves the row in place: bring it back instead of leaving a hole.
    LaunchedEffect(swipe.currentValue) {
        if (swipe.currentValue != SwipeToDismissBoxValue.Settled) {
            delay(SWIPE_RESET_MILLIS)
            swipe.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag(MealEditTags.row(index)),
        backgroundContent = { SwipeDeleteBackground(swipe.dismissDirection) },
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(VytaShapes.Card)
                    .background(VytaTheme.colors.surf)
                    // A typed value opens the keyboard: bring the whole card into view above it.
                    .onFocusChanged { if (it.hasFocus) scope.launch { requester.bringIntoView() } }
                    .padding(start = CardPadding, top = VytaSpacing.M, end = VytaSpacing.S, bottom = VytaSpacing.S)
                    .testTag(MealEditTags.item(index)),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            RowHeader(index, row, onEvent)
            RowControls(index, row, onEvent)
            if (row.invalidValue != null) RangeHint(row)
        }
    }
}

@Composable
private fun SwipeDeleteBackground(direction: SwipeToDismissBoxValue) {
    // Drawn only while the row is being pulled: behind a resting card its rounded corners would show the red.
    if (direction != SwipeToDismissBoxValue.EndToStart) return
    val colors = VytaTheme.colors
    Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
        Column(
            modifier =
                Modifier
                    .width(SwipeLabelWidth)
                    .fillMaxHeight()
                    .clip(VytaShapes.Card)
                    .background(colors.error),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_trash),
                contentDescription = null,
                tint = colors.surf,
                modifier = Modifier.size(IconSize),
            )
            Text(
                text = stringResource(R.string.meal_edit_menu_delete),
                style = MaterialTheme.typography.labelMedium,
                color = colors.surf,
            )
        }
    }
}

/** Name (two lines, then an ellipsis) with its household weight, and the calories; stacked at the largest fonts. */
@Composable
private fun RowHeader(
    index: Int,
    row: MealEditItem,
    onEvent: (MealEditEvent) -> Unit,
) {
    val item = row.item
    val id = item.entryId
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    val household = item.quantity as? ItemQuantity.Household
    val moveLabel = stringResource(R.string.meal_edit_menu_move)
    val deleteLabel = stringResource(R.string.meal_edit_menu_delete)
    val kcal =
        if (row.invalidValue != null) {
            stringResource(R.string.meal_edit_kcal_unknown)
        } else {
            stringResource(R.string.meal_edit_kcal, NumberFormat.integer(item.kcal))
        }
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val nameBlock: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier = modifier) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = VytaTheme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (household != null) {
                Text(
                    text = stringResource(R.string.meal_edit_approx, amountText(household.grams)),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                )
            }
        }
    }
    val kcalText: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = kcal,
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            maxLines = 1,
            softWrap = false,
            modifier = modifier,
        )
    }
    val actions =
        Modifier.semantics(mergeDescendants = true) {
            customActions =
                listOf(
                    CustomAccessibilityAction(moveLabel) {
                        onEvent(MealEditEvent.OpenMove(id))
                        true
                    },
                    CustomAccessibilityAction(deleteLabel) {
                        onEvent(MealEditEvent.Delete(id))
                        true
                    },
                )
        }
    if (stacked) {
        Column(modifier = actions.fillMaxWidth().padding(end = VytaSpacing.S).testTag(MealEditTags.header(index))) {
            nameBlock(Modifier)
            kcalText(Modifier)
        }
    } else {
        Row(
            modifier = actions.fillMaxWidth().testTag(MealEditTags.header(index)),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            nameBlock(Modifier.weight(1f))
            kcalText(Modifier.padding(end = VytaSpacing.S, top = VytaSpacing.Xs))
        }
    }
}

@Composable
private fun RowControls(
    index: Int,
    row: MealEditItem,
    onEvent: (MealEditEvent) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        QuantityStepper(row, onEvent, Modifier.weight(1f))
        RowMenu(index, row, onEvent)
    }
}

/** "⋮" with "Перенести в…" and "Удалить". */
@Composable
private fun RowMenu(
    index: Int,
    row: MealEditItem,
    onEvent: (MealEditEvent) -> Unit,
) {
    val id = row.item.entryId
    val name = row.item.name ?: stringResource(R.string.diary_item_unknown)
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier =
                Modifier
                    .size(VytaSpacing.MinTouchTarget)
                    .clip(CircleShape)
                    .background(if (open) VytaTheme.colors.surf2 else Color.Transparent)
                    .clickable(role = Role.Button) { open = true }
                    .semantics { contentDescription = "" }
                    .testTag(MealEditTags.menu(index)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_dots_three_vertical),
                contentDescription = stringResource(R.string.meal_edit_more, name),
                tint = VytaTheme.colors.sec,
                modifier = Modifier.size(IconSize),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(MenuWidth),
        ) {
            MenuEntry(
                R.drawable.ic_ph_arrow_bend_up_right,
                R.string.meal_edit_menu_move,
                false,
                MealEditTags.move(index),
            ) {
                open = false
                onEvent(MealEditEvent.OpenMove(id))
            }
            MenuEntry(
                R.drawable.ic_ph_trash,
                R.string.meal_edit_menu_delete,
                destructive = true,
                tag = MealEditTags.delete(index),
            ) {
                open = false
                onEvent(MealEditEvent.Delete(id))
            }
        }
    }
}

@Composable
private fun MenuEntry(
    icon: Int,
    label: Int,
    destructive: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = VytaTheme.colors
    val tint = if (destructive) colors.error else colors.ink
    DropdownMenuItem(
        text = { Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = tint) },
        leadingIcon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (destructive) colors.error else colors.sec,
            )
        },
        onClick = onClick,
        modifier = Modifier.padding(horizontal = VytaSpacing.Xs).testTag(tag),
    )
}

@Composable
private fun RangeHint(row: MealEditItem) {
    val household = row.item.quantity is ItemQuantity.Household
    Text(
        text =
            stringResource(
                if (household) R.string.meal_edit_range_units else R.string.meal_edit_range_grams,
                amountText(row.minValue),
                amountText(row.maxValue),
            ),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.error,
        modifier =
            Modifier
                .padding(horizontal = VytaSpacing.Xs)
                .semantics { liveRegion = LiveRegionMode.Assertive }
                .testTag(MealEditTags.RANGE_HINT),
    )
}

@Composable
private fun QuantityStepper(
    row: MealEditItem,
    onEvent: (MealEditEvent) -> Unit,
    modifier: Modifier,
) {
    val id = row.item.entryId
    val name = row.item.name ?: stringResource(R.string.diary_item_unknown)
    val quantity = row.item.quantity
    val grams = quantity is ItemQuantity.Mass
    val stored = if (quantity is ItemQuantity.Household) quantity.quantity else quantity.grams
    // A rejected typed value is shown as typed until it is corrected.
    val value = row.invalidValue ?: stored
    val unit =
        if (quantity is ItemQuantity.Household) {
            // "шт" stays "шт"; a named unit reads "× стаканчик", right for 1, 2, 5 and 0,5 alike.
            HouseholdText.suffix(quantity.unitName)
        } else {
            stringResource(
                R.string.meal_edit_unit_grams,
            )
        }
    VytaStepper(
        label =
            if (grams) {
                stringResource(R.string.meal_edit_label_grams, name)
            } else {
                stringResource(R.string.meal_edit_label_units, name, unit)
            },
        valueText = amountText(value),
        unit = unit,
        decrementDescription =
            stringResource(if (grams) R.string.meal_edit_less_grams else R.string.meal_edit_less_unit, name),
        incrementDescription =
            stringResource(if (grams) R.string.meal_edit_more_grams else R.string.meal_edit_more_unit, name),
        onDecrement = { onEvent(MealEditEvent.Step(id, up = false)) },
        onIncrement = { onEvent(MealEditEvent.Step(id, up = true)) },
        rangeInfo =
            ProgressBarRangeInfo(
                value.toFloat().coerceIn(row.minValue.toFloat(), row.maxValue.toFloat()),
                row.minValue.toFloat()..row.maxValue.toFloat(),
            ),
        modifier = modifier,
        size = VytaStepperSize.Compact,
        canDecrement = row.canDecrement,
        canIncrement = row.canIncrement,
        // The stepper clamps what it hands over; a wide range lets the ViewModel see (and name) a value outside
        // what the diary accepts instead of silently changing it.
        typing =
            VytaStepperTyping(
                min = 0.0,
                max = TYPING_LIMIT,
                onValue = { onEvent(MealEditEvent.SetValue(id, it)) },
                actionDescription = stringResource(R.string.meal_edit_type_value),
            ),
        error = row.invalidValue != null,
    )
}

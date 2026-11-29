@file:Suppress("TooManyFunctions") // small composables of one screen, kept together

package app.vyta.ui.mealedit

import android.content.res.Resources
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.vyta.R
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.MealEditEffect
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.MealEditItem
import app.vyta.shared.presentation.diary.MealEditUiState
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.shared.presentation.diary.SlotChoice
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaSheetBody
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.diary.DetailsLine
import app.vyta.ui.diary.SnackSpec
import app.vyta.ui.diary.SnackbarEffects
import app.vyta.ui.diary.amountText
import app.vyta.ui.diary.clockText
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import java.util.Locale

/** Test tags of the meal editor. */
object MealEditTags {
    const val SCREEN = "meal_edit_screen"
    const val SUMMARY = "meal_edit_summary"
    const val DONE = "meal_edit_done"
    const val TOTAL = "meal_edit_total"
    const val COPY = "meal_edit_copy"
    const val ADD_MORE = "meal_edit_add"
    const val EMPTY = "meal_edit_empty"
    const val RANGE_HINT = "meal_edit_range_hint"

    fun item(index: Int) = "meal_edit_item_$index"

    fun move(index: Int) = "meal_edit_move_$index"

    fun delete(index: Int) = "meal_edit_delete_$index"

    fun target(slotKey: String) = "meal_edit_target_$slotKey"
}

private val CardPadding = 16.dp
private val IconSize = 22.dp
private val SheetRowHeight = 56.dp
private val Russian: Locale = Locale.forLanguageTag("ru")

/** Where the editor leads. */
class MealEditNavigation(
    val onBack: () -> Unit,
    val onAddMore: () -> Unit,
) {
    companion object {
        val None = MealEditNavigation({}, {})
    }
}

/** The meal editor of [date] and [slotKey]: state from the ViewModel, leaving through [navigator]. */
@Composable
fun MealEditScreen(
    date: LocalDate,
    slotKey: String,
    navigator: VytaNavigator,
    modifier: Modifier = Modifier,
    viewModel: MealEditViewModel = koinViewModel { parametersOf(date, slotKey) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val navigation =
        remember(navigator, date, slotKey) {
            MealEditNavigation(navigator::back) { navigator.openSearch(date, slotKey) }
        }
    SnackbarEffects(viewModel.effects, snackbar) { effect ->
        effect.toSpec(resources) { viewModel.onEvent(MealEditEvent.Undo(it)) }
    }
    CloseEffect(viewModel, navigation.onBack)
    MealEditContent(state, snackbar, viewModel::onEvent, navigation, modifier)
}

/** Leaves once everything is saved, and only while the screen is visible (a close that arrives later waits). */
@Composable
private fun CloseEffect(viewModel: MealEditViewModel, onClose: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.closeRequests.collect { onClose() }
        }
    }
}

/** The editor without a ViewModel. */
@Composable
fun MealEditContent(
    state: MealEditUiState,
    snackbarHost: SnackbarHostState,
    onEvent: (MealEditEvent) -> Unit,
    navigation: MealEditNavigation,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).testTag(MealEditTags.SCREEN),
    ) {
        // The keyboard lifts the whole column, so the field being typed in and the buttons stay visible.
        Column(modifier = Modifier.fillMaxSize().imePadding()) {
            MealEditHeader(state, navigation.onBack)
            MealEditBody(state, onEvent, navigation, Modifier.weight(1f))
            MealEditBottomBar(state, onDone = { onEvent(MealEditEvent.Done) })
        }
        VytaSnackbarHost(
            state = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomObstruction.current.height),
        )
    }
    val moving = state.items.firstOrNull { it.item.entryId == state.movingEntryId }
    if (moving != null) {
        MoveSheet(moving.item, state.moveTargets, onEvent)
    }
}

@Composable
private fun MealEditHeader(state: MealEditUiState, onBack: () -> Unit) {
    val name = state.slotName ?: stringResource(R.string.diary_meal_generic)
    val title = state.firstMinute?.let { stringResource(R.string.meal_edit_title, name, clockText(it)) } ?: name
    Column {
        VytaTopBar(onBack = onBack, title = title)
        // Nothing is said before the meal is loaded: "0 ккал" would be a claim about data that is not there yet.
        if (state.loaded) {
            Column(modifier = Modifier.padding(horizontal = VytaSpacing.Screen)) {
                Text(
                    text = summaryText(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.testTag(MealEditTags.SUMMARY),
                )
                if (state.showDetails) DetailsLine(state.details)
            }
        }
    }
}

@Composable
private fun summaryText(state: MealEditUiState): String =
    stringResource(
        R.string.meal_edit_summary,
        NumberFormat.integer(state.sums.kcalRounded),
        NumberFormat.integer(state.sums.proteinRounded),
        NumberFormat.integer(state.sums.fatRounded),
        NumberFormat.integer(state.sums.carbsRounded),
    )

@Composable
private fun MealEditBody(
    state: MealEditUiState,
    onEvent: (MealEditEvent) -> Unit,
    navigation: MealEditNavigation,
    modifier: Modifier,
) {
    val name = state.slotName ?: stringResource(R.string.diary_meal_generic)
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(VytaSpacing.Screen),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        if (state.loaded && state.items.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.meal_edit_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.padding(VytaSpacing.L).testTag(MealEditTags.EMPTY),
                )
            }
        }
        items(state.items.withIndex().toList(), key = { it.value.item.entryId }) { (index, row) ->
            ItemCard(index, row, hint = state.rangeHintEntryId == row.item.entryId, onEvent)
        }
        item(key = "add") {
            VytaOutlineButton(
                text = stringResource(R.string.meal_edit_add_to, name.lowercase(Russian)),
                onClick = navigation.onAddMore,
                modifier = Modifier.fillMaxWidth().testTag(MealEditTags.ADD_MORE),
                leadingIcon = R.drawable.ic_ph_plus,
            )
        }
        if (state.canCopyToTomorrow) {
            item(key = "copy") {
                VytaOutlineButton(
                    text = stringResource(R.string.meal_edit_copy_tomorrow),
                    onClick = { onEvent(MealEditEvent.CopyToTomorrow) },
                    modifier = Modifier.fillMaxWidth().testTag(MealEditTags.COPY),
                    leadingIcon = R.drawable.ic_ph_copy,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemCard(
    index: Int,
    row: MealEditItem,
    hint: Boolean,
    onEvent: (MealEditEvent) -> Unit,
) {
    val item = row.item
    val id = item.entryId
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(VytaTheme.colors.surf)
                .bringIntoViewRequester(requester)
                // A typed value opens the keyboard: bring the whole card into view above it.
                .onFocusChanged { if (it.hasFocus) scope.launch { requester.bringIntoView() } }
                .padding(start = CardPadding, top = VytaSpacing.M, end = VytaSpacing.S, bottom = VytaSpacing.S)
                .testTag(MealEditTags.item(index)),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        ItemHeader(item, name)
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuantityStepper(row, name, onEvent, Modifier.weight(1f))
            IconButton(
                icon = R.drawable.ic_ph_arrow_bend_up_right,
                description = stringResource(R.string.meal_edit_move, name),
                tag = MealEditTags.move(index),
                onClick = { onEvent(MealEditEvent.OpenMove(id)) },
            )
            // A hand that taps "move" must not land on "delete": a wider gap before the destructive one.
            Box(modifier = Modifier.width(VytaSpacing.M))
            IconButton(
                icon = R.drawable.ic_ph_trash,
                description = stringResource(R.string.meal_edit_delete, name),
                tag = MealEditTags.delete(index),
                onClick = { onEvent(MealEditEvent.Delete(id)) },
            )
        }
        if (hint) RangeHint(row)
    }
}

@Composable
private fun IconButton(
    icon: Int,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(IconSize),
        )
    }
}

/** Name (shortened with an ellipsis, never pushing the figure away) and kcal; a household unit shows its weight. */
@Composable
private fun ItemHeader(item: DiaryItem, name: String) {
    val household = item.quantity as? ItemQuantity.Household
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = VytaTheme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (household != null) {
                Text(
                    text = stringResource(R.string.meal_edit_approx, amountText(household.grams)),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                )
            }
        }
        Text(
            text = stringResource(R.string.meal_edit_kcal, NumberFormat.integer(item.kcal)),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(end = VytaSpacing.S),
        )
    }
}

@Composable
private fun RangeHint(row: MealEditItem) {
    val household = row.item.quantity is ItemQuantity.Household
    val min = amountText(row.minValue)
    val max = amountText(row.maxValue)
    Text(
        text =
            stringResource(
                if (household) R.string.meal_edit_range_units else R.string.meal_edit_range_grams,
                min,
                max,
            ),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = Modifier.testTag(MealEditTags.RANGE_HINT),
    )
}

@Composable
private fun QuantityStepper(
    row: MealEditItem,
    name: String,
    onEvent: (MealEditEvent) -> Unit,
    modifier: Modifier,
) {
    val id = row.item.entryId
    val quantity = row.item.quantity
    val grams = quantity is ItemQuantity.Mass
    val value = if (quantity is ItemQuantity.Household) quantity.quantity else quantity.grams
    val unit =
        if (quantity is ItemQuantity.Household) {
            quantity.unitName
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
        rangeInfo = ProgressBarRangeInfo(value.toFloat(), row.minValue.toFloat()..row.maxValue.toFloat()),
        modifier = modifier,
        size = VytaStepperSize.Compact,
        canDecrement = row.canDecrement,
        canIncrement = row.canIncrement,
        // The stepper clamps what it hands over; a wide range lets the ViewModel see (and name) a value outside
        // what the diary accepts, then clamp it itself.
        typing =
            VytaStepperTyping(
                min = 0.0,
                max = TYPING_LIMIT,
                onValue = { onEvent(MealEditEvent.SetValue(id, it)) },
                actionDescription = stringResource(R.string.meal_edit_type_value),
            ),
    )
}

private const val TYPING_LIMIT = 1_000_000.0

@Composable
private fun MealEditBottomBar(state: MealEditUiState, onDone: () -> Unit) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(VytaTheme.colors.surf)
                .reportsBottomObstruction()
                .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        HorizontalDivider(color = VytaTheme.colors.dockLine)
        Column(
            modifier = Modifier.padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.M),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = stringResource(R.string.meal_edit_total),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                )
                Text(
                    text = stringResource(R.string.meal_edit_kcal, NumberFormat.integer(state.sums.kcalRounded)),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.testTag(MealEditTags.TOTAL),
                )
            }
            VytaPrimaryButton(
                text = stringResource(R.string.meal_edit_done),
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().testTag(MealEditTags.DONE),
            )
        }
    }
}

/** "Move to…": one 56 dp row per other meal. */
@Composable
private fun MoveSheet(
    item: DiaryItem,
    targets: List<SlotChoice>,
    onEvent: (MealEditEvent) -> Unit,
) {
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    VytaBottomSheet(onDismiss = { onEvent(MealEditEvent.DismissMove) }) { dismiss ->
        VytaSheetBody(
            title = stringResource(R.string.meal_edit_move_title),
            message = stringResource(R.string.meal_edit_move_message, name),
        ) {
            Column {
                targets.forEach { target ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SheetRowHeight)
                                .clip(VytaShapes.Control)
                                .clickable(role = Role.Button) { dismiss { onEvent(MealEditEvent.MoveTo(target.key)) } }
                                .padding(horizontal = VytaSpacing.S)
                                .testTag(MealEditTags.target(target.key)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = target.name ?: stringResource(R.string.diary_meal_generic),
                            style = MaterialTheme.typography.titleSmall,
                            color = VytaTheme.colors.ink,
                        )
                    }
                }
            }
        }
    }
}

/** Text of an editor effect. */
internal fun MealEditEffect.toSpec(resources: Resources, undo: (MealUndo) -> Unit): SnackSpec =
    when (this) {
        is MealEditEffect.Undoable -> this.undo.toSnack(resources) { undo(this.undo) }
        MealEditEffect.ActionFailed -> SnackSpec(resources.getString(R.string.meal_edit_snack_failed))
    }

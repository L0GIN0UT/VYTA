@file:Suppress("TooManyFunctions", "MatchingDeclarationName") // small composables of one list screen

package app.vyta.ui.settings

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.shared.presentation.profile.MealSlotProblem
import app.vyta.shared.presentation.profile.MealSlotRow
import app.vyta.shared.presentation.profile.MealSlotsEvent
import app.vyta.shared.presentation.profile.MealSlotsSettingsViewModel
import app.vyta.shared.presentation.profile.MealSlotsUiState
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec
import org.koin.compose.viewmodel.koinViewModel

object MealsTags {
    const val SCREEN = "meals_screen"
    const val ADD = "meals_add"
    const val FIELD = "meals_field"
    const val HINT = "meals_hint"

    fun row(key: String) = "meals_row_$key"

    fun hide(key: String) = "meals_hide_$key"

    fun handle(key: String) = "meals_handle_$key"

    const val MENU_UP = "meals_menu_up"
    const val MENU_DOWN = "meals_menu_down"
}

private val RowMin = 64.dp
private val RowGap = VytaSpacing.S
private val HandleSize = 48.dp
private val IconSize = 24.dp

@Composable
fun MealsSettingsRoot(onBack: () -> Unit) {
    val viewModel = koinViewModel<MealSlotsSettingsViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    MealsSettingsScreen(state, viewModel::onEvent, onBack)
}

@Composable
fun MealsSettingsScreen(
    state: MealSlotsUiState,
    onEvent: (MealSlotsEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    dragSetup: (MealsDragState) -> Unit = {},
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    SettingsFrame(
        title = stringResource(R.string.meals_title),
        onBack = onBack,
        modifier = modifier,
        tag = MealsTags.SCREEN,
    ) {
        Caption(stringResource(R.string.meals_subtitle))
        val gap = with(LocalDensity.current) { RowGap.toPx() }
        val haptics by rememberUpdatedState(LocalHapticFeedback.current)
        val send by rememberUpdatedState(onEvent)
        val scope = rememberCoroutineScope()
        val drag =
            remember(gap) {
                MealsDragState(gap, scope) { key, index ->
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    send(MealSlotsEvent.MoveTo(key, index))
                }.also(dragSetup)
            }
        drag.motion = vytaSpec()
        val storedKeys = state.rows.map { it.key }
        LaunchedEffect(storedKeys, state.problem) { drag.sync(storedKeys, failed = state.problem != null) }
        val byKey = state.rows.associateBy { it.key }
        val shown = if (drag.order.toSet() == byKey.keys) drag.order.mapNotNull { byKey[it] } else state.rows
        Column(verticalArrangement = Arrangement.spacedBy(RowGap)) {
            shown.forEach { row ->
                key(row.key) {
                    MealRow(
                        row = row,
                        editing = editing == row.key,
                        drag = drag,
                        onEdit = { editing = row.key },
                        onRename = {
                            editing = null
                            if (it.trim() != row.name) onEvent(MealSlotsEvent.Rename(row.key, it))
                        },
                        onEvent = onEvent,
                    )
                }
            }
            if (adding) {
                NameField(initial = "", label = stringResource(R.string.meals_add_label)) {
                    adding = false
                    if (it.isNotBlank()) onEvent(MealSlotsEvent.Add(it))
                }
            } else {
                AddRow { adding = true }
            }
        }
        state.problem?.let { Problem(it) }
        Caption(
            text =
                stringResource(
                    when {
                        drag.dragging -> R.string.meals_hint_dragging
                        editing != null || adding -> R.string.meals_hint_rename
                        else -> R.string.meals_hint_default
                    },
                ),
            modifier = Modifier.testTag(MealsTags.HINT),
        )
    }
}

@Composable
private fun Problem(problem: MealSlotProblem) {
    Text(
        text =
            stringResource(
                when (problem) {
                    MealSlotProblem.NAME_INVALID -> R.string.meals_problem_name
                    MealSlotProblem.SYNC_PENDING -> R.string.meals_problem_sync
                    MealSlotProblem.FAILED -> R.string.meals_problem_failed
                },
            ),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.error,
    )
}

@Composable
private fun MealRow(
    row: MealSlotRow,
    editing: Boolean,
    drag: MealsDragState,
    onEdit: () -> Unit,
    onRename: (String) -> Unit,
    onEvent: (MealSlotsEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    val up = stringResource(R.string.meals_up)
    val down = stringResource(R.string.meals_down)
    val actions =
        buildList {
            if (row.canMoveUp) {
                add(
                    CustomAccessibilityAction(up) {
                        onEvent(MealSlotsEvent.MoveUp(row.key))
                        true
                    },
                )
            }
            if (row.canMoveDown) {
                add(
                    CustomAccessibilityAction(down) {
                        onEvent(MealSlotsEvent.MoveDown(row.key))
                        true
                    },
                )
            }
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .draggableRow(drag, row.key)
                .heightIn(min = RowMin)
                .clip(VytaShapes.Button)
                .background(colors.surf)
                .padding(start = VytaSpacing.Xs, end = VytaSpacing.S, top = VytaSpacing.S, bottom = VytaSpacing.S)
                .semantics { customActions = actions }
                .testTag(MealsTags.row(row.key)),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Handle(row, drag, onEvent)
        if (editing) {
            Box(Modifier.weight(1f)) { NameField(initial = row.name, label = null, onDone = onRename) }
        } else {
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .clickable(role = Role.Button, onClick = onEdit),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (row.hidden) colors.sec else colors.ink,
                )
                if (row.hidden) {
                    Text(
                        text = stringResource(R.string.meals_hidden_tag),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                }
            }
        }
        val eyeLabel = stringResource(if (row.hidden) R.string.meals_show else R.string.meals_hide, row.name)
        Box(
            modifier =
                Modifier
                    .size(HandleSize)
                    .clickable(enabled = row.canHide, role = Role.Button) {
                        onEvent(MealSlotsEvent.SetHidden(row.key, !row.hidden))
                    }.testTag(MealsTags.hide(row.key)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (row.hidden) R.drawable.ic_ph_eye_slash else R.drawable.ic_ph_eye),
                contentDescription = eyeLabel,
                tint = if (row.canHide) (if (row.hidden) colors.sec else colors.ink) else colors.line,
                modifier = Modifier.size(IconSize),
            )
        }
    }
}

/**
 * The drag handle: hold and drag to move the row; a plain tap opens "Выше / Ниже" (the same moves are also TalkBack
 * actions of the row).
 */
@Composable
private fun Handle(
    row: MealSlotRow,
    drag: MealsDragState,
    onEvent: (MealSlotsEvent) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier =
                Modifier
                    .size(HandleSize)
                    .dragHandle(drag, row.key)
                    .clickable(role = Role.Button) {
                        // The finger-up that ends a drag also arrives as a tap: it must not open the menu.
                        if (!drag.justDragged()) open = true
                    }.testTag(MealsTags.handle(row.key)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_dots_six_vertical),
                contentDescription = stringResource(R.string.meals_handle_description, row.name),
                tint = VytaTheme.colors.sec,
                modifier = Modifier.size(IconSize),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.meals_up)) },
                enabled = row.canMoveUp,
                onClick = {
                    open = false
                    onEvent(MealSlotsEvent.MoveUp(row.key))
                },
                modifier = Modifier.testTag(MealsTags.MENU_UP),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.meals_down)) },
                enabled = row.canMoveDown,
                onClick = {
                    open = false
                    onEvent(MealSlotsEvent.MoveDown(row.key))
                },
                modifier = Modifier.testTag(MealsTags.MENU_DOWN),
            )
        }
    }
}

@Composable
private fun NameField(
    initial: String,
    label: String?,
    onDone: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    VytaTextField(
        value = text,
        onValueChange = { text = it.take(MAX_FIELD_CHARS) },
        label = label ?: stringResource(R.string.meals_add_label),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone(text) }),
        modifier = Modifier.fillMaxWidth().testTag(MealsTags.FIELD),
    )
}

@Composable
private fun AddRow(onClick: () -> Unit) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Button)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.L)
                .testTag(MealsTags.ADD),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_ph_plus), contentDescription = null, tint = colors.accentText)
        Text(
            text = stringResource(R.string.meals_add),
            style = MaterialTheme.typography.titleSmall,
            color = colors.accentText,
        )
    }
}

// A little above the limit so that pasting a long text shows the "до 30 символов" message instead of cutting it.
private const val MAX_FIELD_CHARS = 60

private val previewRows =
    listOf(
        MealSlotRow("breakfast", "Завтрак", hidden = false, canMoveUp = false, canMoveDown = true, canHide = true),
        MealSlotRow("lunch", "Обед", hidden = false, canMoveUp = true, canMoveDown = true, canHide = true),
        MealSlotRow("snack", "Перекус", hidden = true, canMoveUp = true, canMoveDown = true, canHide = true),
        MealSlotRow("late", "Поздний ужин после тренировки", false, true, false, true),
    )

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun MealsPreview() {
    VytaTheme { MealsSettingsScreen(MealSlotsUiState(rows = previewRows), onEvent = {}, onBack = {}) }
}

/** "Обед" lifted and carried one slot down: "Перекус" has already slid up to make room. */
@Suppress("MagicNumber") // sample drag of the preview
@VytaPhonePreviews
@Composable
private fun MealsDraggingPreview() {
    VytaTheme {
        MealsSettingsScreen(
            MealSlotsUiState(rows = previewRows),
            onEvent = {},
            onBack = {},
            dragSetup = { it.lift(previewRows.map { row -> row.key }, key = "lunch", by = 150f) },
        )
    }
}

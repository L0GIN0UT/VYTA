@file:Suppress("TooManyFunctions") // small composables of one screen, kept together

package app.vyta.ui.mealedit

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.vyta.R
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.MealEditEffect
import app.vyta.shared.presentation.diary.MealEditEvent
import app.vyta.shared.presentation.diary.MealEditUiState
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.diary.MealUndo
import app.vyta.shared.presentation.diary.hasInvalidValue
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.diary.DetailsLine
import app.vyta.ui.diary.SnackSpec
import app.vyta.ui.diary.SnackbarEffects
import app.vyta.ui.diary.clockText
import app.vyta.ui.diary.dateText
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.nav.LocalBottomObstruction
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import java.util.Locale

/** Test tags of the meal editor. */
object MealEditTags {
    const val SCREEN = "meal_edit_screen"
    const val SUMMARY = "meal_edit_summary"
    const val DATE = "meal_edit_date"
    const val DONE = "meal_edit_done"
    const val FOOTER = "meal_edit_footer"
    const val COPY = "meal_edit_copy"
    const val ADD_MORE = "meal_edit_add"
    const val EMPTY = "meal_edit_empty"
    const val RANGE_HINT = "meal_edit_range_hint"
    const val MOVE_CANCEL = "meal_edit_move_cancel"

    fun item(index: Int) = "meal_edit_item_$index"

    fun row(index: Int) = "meal_edit_row_$index"

    fun header(index: Int) = "meal_edit_header_$index"

    fun menu(index: Int) = "meal_edit_menu_$index"

    fun move(index: Int) = "meal_edit_move_$index"

    fun delete(index: Int) = "meal_edit_delete_$index"

    fun target(slotKey: String) = "meal_edit_target_$slotKey"
}

private val Russian: Locale = Locale.forLanguageTag("ru")
private val BackIconSize = 24.dp
private const val STACK_BUTTONS_FONT_SCALE = 1.3f
private const val SIDE_BY_SIDE_MIN_WIDTH_DP = 400

/** Where the editor leads. */
class MealEditNavigation(
    val onBack: () -> Unit,
    val onAddMore: () -> Unit,
    val onCopy: () -> Unit = {},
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
            MealEditNavigation(
                onBack = navigator::back,
                onAddMore = { navigator.openSearch(date, slotKey) },
                onCopy = { navigator.openCopyTo(date, slotKey) },
            )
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
            MealEditFooter(state, onDone = { onEvent(MealEditEvent.Done) })
        }
        VytaSnackbarHost(
            state = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomObstruction.current.height),
        )
    }
    val moving = state.items.firstOrNull { it.item.entryId == state.movingEntryId }
    if (moving != null) {
        MealEditMoveSheet(moving.item, state.moveTargets, onEvent)
    }
}

/** Back, then "Завтрак, 8:40", the day ("сегодня, 29 ноября", always) and what the meal adds up to. */
@Composable
private fun MealEditHeader(state: MealEditUiState, onBack: () -> Unit) {
    val name = state.slotName ?: stringResource(R.string.diary_meal_generic)
    val title = state.firstMinute?.let { stringResource(R.string.meal_edit_title, name, clockText(it)) } ?: name
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = VytaSpacing.S, end = VytaSpacing.Screen),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Box(
            modifier =
                Modifier
                    .size(VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Button)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = "" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_left),
                contentDescription = stringResource(R.string.action_back),
                tint = VytaTheme.colors.ink,
                modifier = Modifier.size(BackIconSize),
            )
        }
        Column(modifier = Modifier.weight(1f).padding(top = VytaSpacing.Xs, bottom = VytaSpacing.S)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = VytaTheme.colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = dayText(state),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
                modifier = Modifier.testTag(MealEditTags.DATE),
            )
            // Nothing is said before the meal is loaded: "0 ккал" would be a claim about data that is not there yet.
            if (state.loaded) {
                Text(
                    text = summaryText(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = VytaTheme.colors.sec,
                    modifier = Modifier.testTag(MealEditTags.SUMMARY),
                )
                if (state.showDetails) DetailsLine(state.details)
            }
        }
    }
}

/** "сегодня, 29 ноября"; the same for yesterday and tomorrow, the plain date for any other day. */
@Composable
private fun dayText(state: MealEditUiState): String {
    val date = dateText(state.date, state.today)
    return when (state.today.daysUntil(state.date)) {
        0 -> stringResource(R.string.meal_edit_date_today, date)
        -1 -> stringResource(R.string.meal_edit_date_yesterday, date)
        1 -> stringResource(R.string.meal_edit_date_tomorrow, date)
        else -> date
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
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = VytaSpacing.Screen, end = VytaSpacing.Screen, top = VytaSpacing.M),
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
            MealEditRowCard(index, row, onEvent)
        }
        item(key = "buttons") {
            ActionButtons(state, navigation)
        }
        item(key = "bottom") { Box(modifier = Modifier.height(VytaSpacing.L)) }
    }
}

/** "Добавить в завтрак" and "Копировать в…"; stacked once the font is large, so neither label is squeezed. */
@Composable
private fun ActionButtons(state: MealEditUiState, navigation: MealEditNavigation) {
    val name = (state.slotName ?: stringResource(R.string.diary_meal_generic)).lowercase(Russian)
    // Side by side the first label would break inside a word on a narrow phone (360 dp), so it stacks there.
    val stacked =
        LocalDensity.current.fontScale >= STACK_BUTTONS_FONT_SCALE ||
            LocalConfiguration.current.screenWidthDp < SIDE_BY_SIDE_MIN_WIDTH_DP
    val add: @Composable (Modifier) -> Unit = { modifier ->
        VytaOutlineButton(
            text = stringResource(R.string.meal_edit_add_to, name),
            onClick = navigation.onAddMore,
            modifier = modifier.testTag(MealEditTags.ADD_MORE),
            leadingIcon = R.drawable.ic_ph_plus,
        )
    }
    val copy: @Composable (Modifier) -> Unit = { modifier ->
        if (state.items.isNotEmpty()) {
            VytaOutlineButton(
                text = stringResource(R.string.meal_edit_copy_to),
                onClick = navigation.onCopy,
                modifier = modifier.testTag(MealEditTags.COPY),
                leadingIcon = R.drawable.ic_ph_copy,
            )
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            add(Modifier.fillMaxWidth())
            copy(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            // "Копировать в…" keeps the width of its label (it must not break); "Добавить в завтрак" takes the rest
            // and may use two lines.
            add(Modifier.weight(1f).fillMaxHeight())
            copy(Modifier.fillMaxHeight())
        }
    }
}

/** What is left of the day (or what must be fixed first) above the one primary button. */
@Composable
private fun MealEditFooter(state: MealEditUiState, onDone: () -> Unit) {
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
            Text(
                text = footerText(state),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(MealEditTags.FOOTER),
            )
            VytaPrimaryButton(
                text = stringResource(R.string.meal_edit_done),
                onClick = onDone,
                enabled = !state.hasInvalidValue,
                modifier = Modifier.fillMaxWidth().testTag(MealEditTags.DONE),
            )
        }
    }
}

@Composable
private fun footerText(state: MealEditUiState): String {
    val remaining = state.remainingKcal
    return when {
        state.hasInvalidValue -> {
            val units = state.items.any { it.invalidValue != null && it.item.quantity is ItemQuantity.Household }
            stringResource(if (units) R.string.meal_edit_fix_units else R.string.meal_edit_fix_grams)
        }

        state.date == state.today && remaining != null && remaining >= 0 -> {
            stringResource(R.string.meal_edit_remaining, NumberFormat.integer(remaining))
        }

        state.date == state.today && remaining != null -> {
            stringResource(R.string.meal_edit_over, NumberFormat.integer(-remaining))
        }

        else -> {
            stringResource(R.string.meal_edit_day_eaten, NumberFormat.integer(state.dayKcal))
        }
    }
}

/** Text of an editor effect. */
internal fun MealEditEffect.toSpec(resources: Resources, undo: (MealUndo) -> Unit): SnackSpec =
    when (this) {
        is MealEditEffect.Undoable -> this.undo.toSnack(resources) { undo(this.undo) }
        MealEditEffect.ActionFailed -> SnackSpec(resources.getString(R.string.meal_edit_snack_failed))
    }

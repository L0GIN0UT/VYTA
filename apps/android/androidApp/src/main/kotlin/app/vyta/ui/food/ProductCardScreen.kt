@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.food.Nutrients
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val IconSize = 24.dp
private val CaretSize = 20.dp
private val TileMinFontSize = 14.sp
private val TileMaxFontSize = 18.sp
private const val QUARTER_TURN = 90f
private const val NAME_MAX_LINES = 4

/** Product (or recipe) card: pick the amount and the meal, see what it adds, log it. Stateless. */
@Composable
fun ProductCardScreen(
    state: ProductCardUiState,
    onEvent: (ProductCardEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** "Изменить продукт" of an own food that was reviewed. */
    onEdit: () -> Unit = {},
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).imePadding(),
    ) {
        when (state) {
            ProductCardUiState.Loading -> {
                VytaTopBar(onBack = onBack, backDescription = stringResource(R.string.product_back))
            }

            ProductCardUiState.NotFound -> {
                Unreachable(
                    R.string.product_not_found_title,
                    R.string.product_not_found_body,
                    onBack,
                    FoodTags.PRODUCT_NOT_FOUND,
                )
            }

            ProductCardUiState.Unavailable -> {
                Unreachable(
                    R.string.product_unavailable_title,
                    R.string.product_unavailable_body,
                    onBack,
                    FoodTags.PRODUCT_UNAVAILABLE,
                )
            }

            is ProductCardUiState.Ready -> {
                ReadyContent(state, onEvent, onBack, onEdit)
                SharingDialogs(state.sharingDialog, onEvent)
            }
        }
    }
}

@Composable
private fun Unreachable(
    title: Int,
    body: Int,
    onBack: () -> Unit,
    tag: String,
) {
    VytaTopBar(onBack = onBack, backDescription = stringResource(R.string.product_back))
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = VytaSpacing.Xxl).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.headlineMedium,
            color = VytaTheme.colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
            textAlign = TextAlign.Center,
        )
        VytaSecondaryButton(text = stringResource(R.string.product_to_search), onClick = onBack)
    }
}

@Composable
private fun ColumnScope.ReadyContent(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    VytaTopBar(
        onBack = onBack,
        backDescription = stringResource(R.string.product_back),
        actions = {
            if (state.canFavorite) {
                FavoriteSwitch(
                    state.isFavorite,
                ) { onEvent(ProductCardEvent.ToggleFavorite) }
            }
        },
    )
    Column(
        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Header(state)
            state.source?.let { SourceChip(it, medianCount = state.medianCount) }
        }
        PerHundredTiles(state.per100)
        PortionCard(state, onEvent)
        SlotPicker(state, onEvent)
        Details(state, onEvent)
        state.sharing?.let { OwnSharingCard(it, onEvent, onEdit) }
        when (state.source) {
            CardSource.OPEN_FOOD_FACTS -> OffAttribution(Modifier.padding(horizontal = VytaSpacing.S))
            CardSource.OFF_MEDIAN -> OffAttribution(Modifier.padding(horizontal = VytaSpacing.S), median = true)
            else -> Unit
        }
    }
    BottomBar(state, onEvent)
}

/** The star is a switch with a fixed name ("В избранном"); its on/off state is what changes, not its label. */
@Composable
private fun FavoriteSwitch(isFavorite: Boolean, onToggle: () -> Unit) {
    val label = stringResource(R.string.product_favorite_label)
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .toggleable(value = isFavorite, role = Role.Switch) { onToggle() }
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (isFavorite) R.drawable.ic_ph_star_fill else R.drawable.ic_ph_star),
            contentDescription = null,
            tint = if (isFavorite) VytaTheme.colors.accentText else VytaTheme.colors.ink,
            modifier = Modifier.size(IconSize),
        )
    }
}

@Composable
private fun Header(state: ProductCardUiState.Ready) {
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        // Four lines at most; the full name stays in the node's text for screen readers.
        Text(
            state.name,
            style = MaterialTheme.typography.headlineLarge,
            color = VytaTheme.colors.ink,
            maxLines = NAME_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        val subtitle = state.brand ?: if (!state.canFavorite) stringResource(R.string.product_recipe_subtitle) else null
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = VytaTheme.colors.sec)
        }
    }
}

/**
 * The four per-100 g figures as tiles: four abreast when the longest label fits a tile without breaking inside a
 * word (measured, not guessed from the font scale), otherwise a 2x2 grid. A figure never clips: it shrinks (down
 * to 14 sp) on one line, while a label may wrap between words.
 */
@Composable
private fun PerHundredTiles(per100: Nutrients) {
    val tiles =
        listOf(
            formatKcal(per100.kcal) to R.string.product_kcal_unit,
            formatAmount(per100.protein) to R.string.product_protein,
            formatAmount(per100.fat) to R.string.product_fat,
            formatAmount(per100.carbs) to R.string.product_carbs,
        )
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.bodySmall
    val labels = tiles.map { stringResource(it.second) }
    val density = LocalDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Text(
            stringResource(R.string.product_per100_title),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
        BoxWithConstraints {
            val longestLabel = labels.maxOf { measurer.measure(it, labelStyle, softWrap = false).size.width }
            val needed = with(density) { longestLabel.toDp() } + VytaSpacing.S * 2
            val fourAbreast = (maxWidth - VytaSpacing.S * (tiles.size - 1)) / tiles.size >= needed
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                tiles.chunked(if (fourAbreast) tiles.size else 2).forEach { rowTiles ->
                    Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                        rowTiles.forEach { (value, label) -> Tile(value, label, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    value: String,
    label: Int,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .clip(
                    VytaShapes.Control,
                ).background(colors.surf)
                .padding(horizontal = VytaSpacing.S, vertical = VytaSpacing.M),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            value,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = TileMinFontSize, maxFontSize = TileMaxFontSize),
        )
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun PortionCard(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    containerColor: Color? = null,
) {
    val colors = VytaTheme.colors
    val unit = state.selectedUnit
    val gramsUnit = stringResource(R.string.product_grams_unit)
    val label =
        if (unit == null) {
            stringResource(R.string.product_quantity_grams_label)
        } else {
            stringResource(R.string.product_quantity_units_label, unit.name)
        }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(containerColor ?: colors.surf)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        VytaStepper(
            label = label,
            valueText = formatQuantity(state.quantity),
            unit = unit?.name ?: gramsUnit,
            decrementDescription =
                stringResource(
                    if (unit ==
                        null
                    ) {
                        R.string.product_less_grams
                    } else {
                        R.string.product_less_units
                    },
                ),
            incrementDescription =
                stringResource(
                    if (unit ==
                        null
                    ) {
                        R.string.product_more_grams
                    } else {
                        R.string.product_more_units
                    },
                ),
            onDecrement = { onEvent(ProductCardEvent.Step(-1)) },
            onIncrement = { onEvent(ProductCardEvent.Step(1)) },
            rangeInfo = ProgressBarRangeInfo(state.quantity.toFloat(), 0f..state.quantityMax.toFloat()),
            canDecrement = state.canDecrement,
            canIncrement = state.canIncrement,
            typing =
                VytaStepperTyping(
                    min = state.quantityMin,
                    max = state.quantityMax,
                    onValue = { onEvent(ProductCardEvent.QuantityChanged(it)) },
                    actionDescription = stringResource(R.string.product_type_value),
                ),
            modifier = Modifier.testTag(FoodTags.PRODUCT_QUANTITY),
        )
        PortionResult(state)
        if (state.units.isNotEmpty()) {
            VytaRadioChipRow(label = stringResource(R.string.product_unit_label)) {
                VytaRadioChip(
                    text = gramsUnit,
                    selected = unit == null,
                    onClick = { onEvent(ProductCardEvent.UnitSelected(null)) },
                    modifier = Modifier.testTag(FoodTags.unit(null)),
                )
                state.units.forEach { option ->
                    VytaRadioChip(
                        text = option.name,
                        selected = option.id == unit?.id,
                        onClick = { onEvent(ProductCardEvent.UnitSelected(option.id)) },
                        modifier = Modifier.testTag(FoodTags.unit(option.id)),
                    )
                }
            }
        }
        if (unit != null) {
            Text(
                stringResource(R.string.product_unit_hint, unit.name, formatQuantity(unit.grams)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
    }
}

@Composable
private fun PortionResult(state: ProductCardUiState.Ready) {
    val colors = VytaTheme.colors
    val preview = state.preview
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // A live region: the new total is announced (politely) as the amount changes.
        VytaNumberText(
            value = preview?.kcalRounded?.let { NumberFormat.integer(it) } ?: "—",
            unit = stringResource(R.string.product_kcal_unit),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
            unitStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        )
        if (preview != null) {
            val protein = formatAmount(preview.nutrients.protein)
            val fat = formatAmount(preview.nutrients.fat)
            val carbs = formatAmount(preview.nutrients.carbs)
            val spoken = stringResource(R.string.product_macros_spoken, protein, fat, carbs)
            Text(
                stringResource(R.string.product_macros_line, protein, fat, carbs),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
        }
    }
}

@Composable
internal fun SlotPicker(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
    if (state.slots.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Text(
            stringResource(R.string.product_meal_label),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
        VytaRadioChipRow(label = stringResource(R.string.product_meal_label)) {
            state.slots.forEach { slot ->
                VytaRadioChip(
                    text = slot.name,
                    selected = slot.key == state.slotKey,
                    onClick = { onEvent(ProductCardEvent.SlotSelected(slot.key)) },
                    modifier = Modifier.testTag(FoodTags.slot(slot.key)),
                )
            }
        }
    }
}

@Composable
private fun Details(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
    val colors = VytaTheme.colors
    val title = stringResource(R.string.product_details_title)
    val expandedState = stringResource(if (state.detailsExpanded) R.string.state_expanded else R.string.state_collapsed)
    val reduceMotion = LocalReduceMotion.current
    val caretTurn by animateFloatAsState(if (state.detailsExpanded) QUARTER_TURN else 0f, vytaSpec(), label = "caret")
    Column(Modifier.fillMaxWidth().clip(VytaShapes.Card).background(colors.surf)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.ButtonLarge)
                    .clickable(role = Role.Button) { onEvent(ProductCardEvent.ToggleDetails) }
                    .semantics { stateDescription = expandedState }
                    .padding(horizontal = VytaSpacing.L),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.ink, modifier = Modifier.weight(1f))
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(CaretSize).graphicsLayer { rotationZ = caretTurn },
            )
        }
        // A critically damped spring (no bounce); with "remove animations" the rows only appear and disappear.
        AnimatedVisibility(
            visible = state.detailsExpanded,
            enter = if (reduceMotion) EnterTransition.None else expandVertically(spring()) + fadeIn(spring()),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically(spring()) + fadeOut(spring()),
        ) {
            val nutrients = state.preview?.nutrients
            Column(Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.M)) {
                if (state.source == CardSource.OFF_MEDIAN) MedianHow(state.medianCount ?: 0)
                DetailRow(R.string.product_fiber, nutrients?.fiber, nutrients != null)
                DetailRow(R.string.product_sugar, nutrients?.sugar, nutrients != null)
                DetailRow(R.string.product_salt, nutrients?.salt, nutrients != null)
            }
        }
    }
}

/** How a median food was computed (ADR-0014 D7), the first thing the "Подробнее" block says. */
@Composable
private fun MedianHow(count: Int) {
    Text(
        pluralStringResource(R.plurals.source_off_median_how, count, NumberFormat.integer(count)),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = Modifier.fillMaxWidth().padding(vertical = VytaSpacing.S).testTag(FoodTags.MEDIAN_HOW),
    )
}

@Composable
private fun DetailRow(
    label: Int,
    value: Double?,
    known: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = VytaSpacing.MinTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
            modifier = Modifier.weight(1f),
        )
        val text =
            when {
                !known -> "—"
                value == null -> stringResource(R.string.product_no_data)
                else -> formatGrams(value)
            }
        Text(text, style = MaterialTheme.typography.titleSmall, color = VytaTheme.colors.ink)
    }
}

@Composable
private fun BottomBar(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
    val colors = VytaTheme.colors
    val preview = state.preview
    Column(Modifier.fillMaxWidth().background(colors.bg).reportsBottomObstruction()) {
        HorizontalDivider(color = colors.dockLine)
        Column(
            modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            state.error?.let {
                VytaBanner(
                    text = stringResource(it.textRes()),
                    tone = VytaBannerTone.Error,
                    icon = R.drawable.ic_ph_warning_circle,
                )
            }
            state.remainingAfterKcal?.let { remaining ->
                val text =
                    if (remaining >= 0) {
                        stringResource(R.string.product_remaining_after, NumberFormat.integer(remaining))
                    } else {
                        stringResource(R.string.product_over_after, NumberFormat.integer(-remaining))
                    }
                Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
            }
            val slot = state.slots.firstOrNull { it.key == state.slotKey }
            val kcal = preview?.let { NumberFormat.integer(it.kcalRounded) } ?: "—"
            VytaPrimaryButton(
                text = if (state.saving) stringResource(R.string.product_saving) else recordButtonText(slot, kcal),
                onClick = { onEvent(ProductCardEvent.Save) },
                enabled = preview != null && !state.saving,
                disabledReason = if (preview == null) stringResource(R.string.product_record_disabled) else null,
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.PRODUCT_RECORD),
            )
        }
    }
}

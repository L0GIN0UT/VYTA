@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.food.Nutrients
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val IconSize = 24.dp
private val CaretSize = 20.dp

/** Product (or recipe) card: pick the amount and the meal, see what it adds, log it. Stateless. */
@Composable
fun ProductCardScreen(
    state: ProductCardUiState,
    onEvent: (ProductCardEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
    ) {
        when (state) {
            ProductCardUiState.Loading -> {
                VytaTopBar(
                    onBack = onBack,
                    backDescription = stringResource(R.string.product_back),
                )
            }

            ProductCardUiState.NotFound -> {
                NotFound(onBack)
            }

            is ProductCardUiState.Ready -> {
                ReadyContent(state, onEvent, onBack)
            }
        }
    }
}

@Composable
private fun NotFound(onBack: () -> Unit) {
    VytaTopBar(onBack = onBack, backDescription = stringResource(R.string.product_back))
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = VytaSpacing.Xxl).testTag(FoodTags.PRODUCT_NOT_FOUND),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.product_not_found_title),
            style = MaterialTheme.typography.headlineMedium,
            color = VytaTheme.colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.product_not_found_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
        )
    }
}

@Composable
private fun ColumnScope.ReadyContent(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    onBack: () -> Unit,
) {
    VytaTopBar(
        onBack = onBack,
        backDescription = stringResource(R.string.product_back),
        actions = {
            if (state.canFavorite) {
                FavoriteButton(
                    state.isFavorite,
                ) { onEvent(ProductCardEvent.ToggleFavorite) }
            }
        },
    )
    Column(
        modifier =
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        Header(state)
        PerHundredCard(state.per100)
        PortionCard(state, onEvent)
        SlotPicker(state, onEvent)
        Details(state, onEvent)
    }
    BottomBar(state, onEvent)
}

@Composable
private fun FavoriteButton(isFavorite: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (isFavorite) R.string.search_favorite_remove else R.string.search_favorite_add)
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = label
                    selected = isFavorite
                },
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
        Text(
            state.name,
            style = MaterialTheme.typography.headlineLarge,
            color = VytaTheme.colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        val subtitle = state.brand ?: if (!state.canFavorite) stringResource(R.string.product_recipe_subtitle) else null
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = VytaTheme.colors.sec)
        }
    }
}

@Composable
private fun PerHundredCard(per100: Nutrients) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            stringResource(R.string.product_per100_title),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            Figure(formatKcal(per100.kcal), R.string.product_kcal_unit, Modifier.weight(1f))
            Figure(formatAmount(per100.protein), R.string.product_protein, Modifier.weight(1f))
            Figure(formatAmount(per100.fat), R.string.product_fat, Modifier.weight(1f))
            Figure(formatAmount(per100.carbs), R.string.product_carbs, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Figure(
    value: String,
    label: Int,
    modifier: Modifier,
) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = VytaTheme.colors.ink, maxLines = 1)
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            maxLines = 1,
        )
    }
}

@Composable
private fun PortionCard(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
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
                .background(colors.surf)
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
                stringResource(R.string.product_unit_hint, unit.name, NumberFormat.integer(unit.grams.toInt())),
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
        VytaNumberText(
            value = preview?.kcalRounded?.let { NumberFormat.integer(it) } ?: "—",
            unit = stringResource(R.string.product_kcal_unit),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
            unitStyle = MaterialTheme.typography.bodyLarge,
        )
        if (preview != null) {
            Text(
                stringResource(
                    R.string.product_macros_line,
                    formatAmount(preview.nutrients.protein),
                    formatAmount(preview.nutrients.fat),
                    formatAmount(preview.nutrients.carbs),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
            )
        }
    }
}

@Composable
private fun SlotPicker(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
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
                modifier =
                    Modifier.size(CaretSize).graphicsLayer {
                        rotationZ =
                            if (state.detailsExpanded) QUARTER_TURN else 0f
                    },
            )
        }
        if (state.detailsExpanded) {
            val nutrients = state.preview?.nutrients
            Column(Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.M)) {
                DetailRow(R.string.product_fiber, nutrients?.fiber, nutrients != null)
                DetailRow(R.string.product_sugar, nutrients?.sugar, nutrients != null)
                DetailRow(R.string.product_salt, nutrients?.salt, nutrients != null)
            }
        }
    }
}

private const val QUARTER_TURN = 90f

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
                else -> "${formatAmount(value)} ${stringResource(R.string.product_grams_unit)}"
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
            val slotName = state.slots.firstOrNull { it.key == state.slotKey }?.name
            val kcal = preview?.let { NumberFormat.integer(it.kcalRounded) } ?: "—"
            VytaPrimaryButton(
                text =
                    when {
                        state.saving -> stringResource(R.string.product_saving)
                        slotName != null -> stringResource(R.string.product_record, slotName.lowercase(), kcal)
                        else -> stringResource(R.string.product_record_generic, kcal)
                    },
                onClick = { onEvent(ProductCardEvent.Save) },
                enabled = preview != null && !state.saving,
                disabledReason = if (preview == null) stringResource(R.string.product_record_disabled) else null,
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.PRODUCT_RECORD),
            )
        }
    }
}

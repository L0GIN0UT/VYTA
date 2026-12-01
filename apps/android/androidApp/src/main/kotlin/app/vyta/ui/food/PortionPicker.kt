@file:Suppress("MatchingDeclarationName") // the file is the picker; its size enum is only a parameter of it

package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.components.FitRow
import app.vyta.ui.components.FitRowMode
import app.vyta.ui.components.VytaHeroNumber
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaRadioChipRow
import app.vyta.ui.components.VytaRadioGrid
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaStepperTyping
import app.vyta.ui.diary.HouseholdText
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** How big the kcal of the portion is: the card owns the screen, the scanner sheet shares it with the camera. */
internal enum class PortionHero { Card, Sheet }

private val HeroUnitGap = 10.dp
private val SheetHeroSize = 32.sp

/**
 * The portion of an item: unit chips labelled with their grams ("стакан · 200 г"), a − value + stepper, and the
 * result as the hero (kcal) with the macros beside it. One component for the product card and the scanner sheet, so
 * the two behave the same (ux-decisions 8, 9). The kcal is a polite live region: it is announced as the amount moves.
 */
@Composable
internal fun PortionPicker(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    hero: PortionHero = PortionHero.Card,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(containerColor ?: VytaTheme.colors.surf)
                .padding(VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        if (state.units.isNotEmpty()) UnitChips(state, onEvent)
        QuantityStepper(state, onEvent)
        PortionResult(state, hero)
    }
}

@Composable
private fun UnitChips(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
    val gramsUnit = stringResource(R.string.product_grams_unit)
    val selected = state.selectedUnit
    VytaRadioChipRow(label = stringResource(R.string.product_unit_label)) {
        VytaRadioChip(
            text = gramsUnit,
            selected = selected == null,
            onClick = { onEvent(ProductCardEvent.UnitSelected(null)) },
            modifier = Modifier.testTag(FoodTags.unit(null)),
        )
        state.units.forEach { option ->
            VytaRadioChip(
                text = stringResource(R.string.product_unit_chip, option.name, formatQuantity(option.grams)),
                selected = option.id == selected?.id,
                onClick = { onEvent(ProductCardEvent.UnitSelected(option.id)) },
                modifier = Modifier.testTag(FoodTags.unit(option.id)),
            )
        }
    }
}

@Composable
private fun QuantityStepper(state: ProductCardUiState.Ready, onEvent: (ProductCardEvent) -> Unit) {
    val unit = state.selectedUnit
    val inGrams = unit == null
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        VytaStepper(
            label =
                if (inGrams) {
                    stringResource(R.string.product_quantity_grams_label)
                } else {
                    stringResource(R.string.product_quantity_units_label, unit.name)
                },
            valueText = formatQuantity(state.quantity),
            unit = unit?.let { HouseholdText.suffix(it.name) } ?: stringResource(R.string.product_grams_unit),
            decrementDescription =
                stringResource(if (inGrams) R.string.product_less_grams else R.string.product_less_units),
            incrementDescription =
                stringResource(if (inGrams) R.string.product_more_grams else R.string.product_more_units),
            onDecrement = { onEvent(ProductCardEvent.Step(-1)) },
            onIncrement = { onEvent(ProductCardEvent.Step(1)) },
            rangeInfo = ProgressBarRangeInfo(state.quantity.toFloat(), 0f..state.quantityMax.toFloat()),
            size = VytaStepperSize.Compact,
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
        // "2 стакана" is also "400 г": the grams the user will not have to work out.
        val grams = state.preview?.grams
        if (unit != null && grams != null) {
            Text(
                stringResource(R.string.product_unit_total, formatQuantity(grams)),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The kcal of the portion with the macros beside it; they drop under it when they do not fit beside it. */
@Composable
private fun PortionResult(state: ProductCardUiState.Ready, hero: PortionHero) {
    val colors = VytaTheme.colors
    val preview = state.preview
    val style: TextStyle =
        when (hero) {
            PortionHero.Card -> MaterialTheme.typography.displayMedium
            PortionHero.Sheet -> MaterialTheme.typography.displaySmall.copy(fontSize = SheetHeroSize)
        }
    // Side by side, on one bottom line, only while the number and its unit fit on ONE line; otherwise the macros go
    // under it (the unit would otherwise wrap under the number).
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val numberText = preview?.kcalRounded?.let { NumberFormat.integer(it) } ?: "—"
    val unitText = stringResource(R.string.product_kcal_unit)
    val unitStyle = MaterialTheme.typography.bodyLarge
    val heroWidth =
        remember(numberText, unitText, style, density) {
            with(density) {
                val number = measurer.measure(numberText, style, softWrap = false, maxLines = 1).size.width
                val unit = measurer.measure(unitText, unitStyle, softWrap = false, maxLines = 1).size.width
                (number + unit).toDp() + HeroUnitGap
            }
        }
    FitRow(
        modifier = Modifier.fillMaxWidth(),
        mode = FitRowMode.LeadingFill,
        horizontalGap = VytaSpacing.M,
        verticalGap = VytaSpacing.Xs,
        minLeadingWidth = heroWidth,
        verticalAlignment = Alignment.Bottom,
    ) {
        VytaHeroNumber(
            value = preview?.kcalRounded?.let { NumberFormat.integer(it) } ?: "—",
            unit = stringResource(R.string.product_kcal_unit),
            style = style,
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

/** "Приём пищи": four chips in a row, two to a row at large fonts. */
@Composable
internal fun MealPicker(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.slots.isEmpty()) return
    val label = stringResource(R.string.product_meal_label)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            modifier = Modifier.padding(start = VytaSpacing.Xs),
        )
        VytaRadioGrid(
            count = state.slots.size,
            label = label,
            labels = state.slots.map { it.name },
        ) { index, chipModifier ->
            val slot = state.slots[index]
            VytaRadioChip(
                text = slot.name,
                selected = slot.key == state.slotKey,
                onClick = { onEvent(ProductCardEvent.SlotSelected(slot.key)) },
                modifier = chipModifier.testTag(FoodTags.slot(slot.key)),
            )
        }
    }
}

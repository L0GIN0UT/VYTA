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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.food.Nutrients
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val CaretSize = 20.dp
private const val HALF_TURN = 180f
private const val ONE_COLUMN_FONT_SCALE = 1.5f
private const val CARD_COLUMNS = 3
private const val SHEET_COLUMNS = 2

/** One value of the details grid; a [full] cell takes a whole row (the barcode never breaks). */
private class DetailCell(
    val label: Int,
    val value: String,
    val full: Boolean = false,
)

/**
 * "Подробнее": what the decision to log does not need, one tap away. Per 100 g (the same basis as the line under the
 * name): fibre, sugar and salt, the barcode when there is one and, on the card, the macros as well. The details of
 * the day are not here: they belong to the diary (ux-decisions 1, 2).
 */
@Composable
internal fun PortionDetails(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    modifier: Modifier = Modifier,
    withMacros: Boolean = true,
    containerColor: Color? = null,
) {
    val colors = VytaTheme.colors
    val expandedState = stringResource(if (state.detailsExpanded) R.string.state_expanded else R.string.state_collapsed)
    val reduceMotion = LocalReduceMotion.current
    val caretTurn by animateFloatAsState(if (state.detailsExpanded) HALF_TURN else 0f, vytaSpec(), label = "caret")
    val hint = if (state.gtin != null) R.string.product_details_hint_code else R.string.product_details_hint
    Column(modifier.fillMaxWidth().clip(VytaShapes.Card).background(containerColor ?: colors.surf)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.ButtonLarge)
                    .clickable(role = Role.Button) { onEvent(ProductCardEvent.ToggleDetails) }
                    .semantics { stateDescription = expandedState }
                    .testTag(FoodTags.PRODUCT_DETAILS)
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.product_details_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                )
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = colors.sec)
            }
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_down),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(CaretSize).graphicsLayer { rotationZ = caretTurn },
            )
        }
        // A critically damped spring (no bounce); with "remove animations" the cells only appear and disappear.
        AnimatedVisibility(
            visible = state.detailsExpanded,
            enter = if (reduceMotion) EnterTransition.None else expandVertically(spring()) + fadeIn(spring()),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically(spring()) + fadeOut(spring()),
        ) {
            Column {
                if (state.source == CardSource.OFF_MEDIAN) MedianHow(state.medianCount ?: 0)
                DetailsGrid(detailCells(state.per100, state.gtin, withMacros), withMacros)
            }
        }
    }
}

@Composable
private fun detailCells(
    per100: Nutrients,
    gtin: String?,
    withMacros: Boolean,
): List<DetailCell> {
    val noData = stringResource(R.string.product_no_data)
    val macros =
        if (withMacros) {
            listOf(
                DetailCell(R.string.manual_row_protein, formatGrams(per100.protein)),
                DetailCell(R.string.manual_row_fat, formatGrams(per100.fat)),
                DetailCell(R.string.manual_row_carbs, formatGrams(per100.carbs)),
            )
        } else {
            emptyList()
        }
    val minor =
        listOf(
            DetailCell(R.string.product_fiber, per100.fiber?.let { formatGrams(it) } ?: noData),
            DetailCell(R.string.product_sugar, per100.sugar?.let { formatGrams(it) } ?: noData),
            DetailCell(R.string.product_salt, per100.salt?.let { formatGrams(it) } ?: noData),
        )
    val code = gtin?.let { listOf(DetailCell(R.string.product_barcode, it, full = true)) }.orEmpty()
    return macros + minor + code
}

@Composable
private fun DetailsGrid(cells: List<DetailCell>, withMacros: Boolean) {
    val columns =
        when {
            LocalDensity.current.fontScale >= ONE_COLUMN_FONT_SCALE -> 1
            withMacros -> CARD_COLUMNS
            else -> SHEET_COLUMNS
        }
    val rows = cells.filterNot { it.full }.chunked(columns) + cells.filter { it.full }.map { listOf(it) }
    Column(
        modifier = Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(
            stringResource(R.string.product_details_per100),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
        )
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                row.forEach { cell -> DetailValue(cell, Modifier.weight(1f)) }
                // A short row keeps the cell width of the rows above it.
                if (row.size < columns && !row.first().full) {
                    repeat(columns - row.size) { Column(Modifier.weight(1f)) {} }
                }
            }
        }
    }
}

@Composable
private fun DetailValue(cell: DetailCell, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(cell.label), style = MaterialTheme.typography.bodySmall, color = VytaTheme.colors.sec)
        Text(
            cell.value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = VytaTheme.colors.ink,
        )
    }
}

/**
 * Where the data comes from, one quiet line at the end ("Данные: Open Food Facts (ODbL)" is the credit the licence
 * requires). An own food says nothing here: its status row already does.
 */
@Composable
internal fun SourceLine(
    source: CardSource,
    modifier: Modifier = Modifier,
    showOwn: Boolean = false,
) {
    val (text, tag) =
        when (source) {
            CardSource.OPEN_FOOD_FACTS -> {
                stringResource(R.string.source_off_attribution) to FoodTags.OFF_ATTRIBUTION
            }

            CardSource.OFF_MEDIAN -> {
                stringResource(R.string.source_off_median_attribution) to FoodTags.OFF_ATTRIBUTION
            }

            CardSource.VYTA_CATALOG -> {
                stringResource(R.string.source_vyta_line) to FoodTags.SOURCE_LINE
            }

            CardSource.REFERENCE -> {
                stringResource(R.string.source_vyta_reference_line) to FoodTags.SOURCE_LINE
            }

            CardSource.OWN -> {
                if (!showOwn) return
                stringResource(R.string.scanner_found_own) to FoodTags.SOURCE_LINE
            }
        }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = modifier.padding(horizontal = VytaSpacing.Xs).testTag(tag),
    )
}

/** How a median food was computed (ADR-0014 D7), the first thing the "Подробнее" block says. */
@Composable
private fun MedianHow(count: Int) {
    Text(
        pluralStringResource(R.plurals.source_off_median_how, count, NumberFormat.integer(count)),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S)
                .testTag(FoodTags.MEDIAN_HOW),
    )
}

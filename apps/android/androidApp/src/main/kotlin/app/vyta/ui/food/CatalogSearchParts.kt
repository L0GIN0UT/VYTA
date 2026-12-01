package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.ui.theme.VytaPulse
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaPulse

private val RowMinHeight = 64.dp
private val IconSize = 20.dp
private val SkeletonRowHeight = 64.dp
private const val SKELETON_ROWS = 2
private const val TWO_LINE_META_FONT_SCALE = 1.5f

/**
 * The catalog section under the local rows: a heading ("Каталог", "Каталог · ищем…"), then what the catalog answered,
 * a skeleton while it is thinking, or a calm line when it cannot be asked (no network, or paused after 429/503).
 */
internal fun LazyListScope.catalogSection(catalog: CatalogSearchState, onEvent: (SearchEvent) -> Unit) {
    when (catalog) {
        CatalogSearchState.Idle, CatalogSearchState.Failed -> {
            Unit
        }

        CatalogSearchState.Offline -> {
            item(key = "catalog-offline") { OfflineHint(Modifier.padding(top = VytaSpacing.M)) }
        }

        CatalogSearchState.Loading -> {
            item(
                key = "catalog-heading",
            ) { CatalogHeading(stringResource(R.string.search_catalog_heading_loading), Modifier.animateItem()) }
            item(key = "catalog-skeleton") { CatalogSkeleton(Modifier.animateItem()) }
        }

        CatalogSearchState.Paused -> {
            item(key = "catalog-heading") {
                CatalogHeading(stringResource(R.string.search_catalog_heading_paused), Modifier.animateItem())
            }
            item(key = "catalog-paused") { PausedHint(Modifier.animateItem()) }
        }

        is CatalogSearchState.Results -> {
            if (catalog.items.isNotEmpty()) {
                item(
                    key = "catalog-heading",
                ) {
                    CatalogHeading(
                        stringResource(R.string.search_catalog_heading, catalog.items.size),
                        Modifier.animateItem(),
                    )
                }
                itemsIndexed(catalog.items, key = { _, item -> "catalog-" + item.id }) { index, item ->
                    CatalogRow(
                        item,
                        rowShape(index, catalog.items.size),
                        index == catalog.items.lastIndex,
                        onEvent,
                        Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = VytaTheme.colors.sec,
        modifier =
            modifier
                .padding(top = VytaSpacing.L, bottom = VytaSpacing.S, start = VytaSpacing.Xs)
                .semantics { heading() }
                .testTag(FoodTags.SEARCH_CATALOG),
    )
}

@Composable
private fun CatalogRow(
    item: FoodListItem,
    shape: androidx.compose.ui.graphics.Shape,
    isLast: Boolean,
    onEvent: (SearchEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val source =
        stringResource(if (item.fromOpenFoodFacts) R.string.source_open_food_facts else R.string.source_vyta_catalog)
    val kcal = formatKcal(item.kcalPer100)
    val meta =
        item.brand?.let { stringResource(R.string.search_catalog_row_meta_brand, kcal, it, source) }
            ?: stringResource(R.string.search_catalog_row_meta, kcal, source)
    // One line of meta; two when the text is scaled up far enough that it would otherwise be cut.
    val metaLines = if (LocalDensity.current.fontScale >= TWO_LINE_META_FONT_SCALE) 2 else 1
    Column(modifier.background(colors.surf, shape).clip(shape)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowMinHeight)
                    .testTag(FoodTags.SEARCH_CATALOG_ROW)
                    .clickable(role = Role.Button) { onEvent(SearchEvent.OpenCatalogItem(item.id)) }
                    .padding(start = VytaSpacing.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).padding(vertical = VytaSpacing.S),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                    maxLines = metaLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.size(VytaSpacing.MinTouchTarget).padding(end = VytaSpacing.S),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_ph_caret_right), null, Modifier.size(IconSize), colors.sec)
            }
        }
        if (!isLast) HorizontalDivider(color = colors.dockLine)
    }
}

/**
 * Placeholder rows while the catalog answers: pulsing grey bars (static with "remove animations"). The heading above
 * ("Каталог · ищем…") carries the state for screen readers, so the bars themselves are silent.
 */
@Composable
private fun CatalogSkeleton(modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val pulse = rememberVytaPulse()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .clearAndSetSemantics {}
                .testTag(FoodTags.SEARCH_CATALOG_SKELETON),
    ) {
        repeat(SKELETON_ROWS) { index ->
            Column(
                modifier = Modifier.fillMaxWidth().height(SkeletonRowHeight).padding(horizontal = VytaSpacing.L),
                verticalArrangement = Arrangement.spacedBy(SKELETON_GAP, Alignment.CenterVertically),
            ) {
                val nameWidth = if (index % 2 == 0) SKELETON_NAME_WIDTH else SKELETON_NAME_WIDTH_ALT
                SkeletonBar(nameWidth, SKELETON_NAME_BAR, SKELETON_NAME_RADIUS, pulse, index)
                SkeletonBar(SKELETON_META_WIDTH, SKELETON_META_BAR, SKELETON_META_RADIUS, pulse, index)
            }
            if (index < SKELETON_ROWS - 1) HorizontalDivider(color = colors.dockLine)
        }
    }
}

@Composable
private fun SkeletonBar(
    width: Float,
    height: Dp,
    radius: Dp,
    pulse: VytaPulse,
    index: Int,
) {
    Box(
        Modifier
            .fillMaxWidth(width)
            .height(height)
            .graphicsLayer { alpha = pulse.alpha(offset = index * SKELETON_STAGGER) }
            .clip(RoundedCornerShape(radius))
            .background(VytaTheme.colors.track),
    )
}

private const val SKELETON_NAME_WIDTH = 0.62f
private const val SKELETON_NAME_WIDTH_ALT = 0.78f
private const val SKELETON_META_WIDTH = 0.45f
private const val SKELETON_STAGGER = 0.15f
private val SKELETON_GAP = 8.dp
private val SKELETON_NAME_BAR = 14.dp
private val SKELETON_META_BAR = 11.dp
private val SKELETON_NAME_RADIUS = 7.dp
private val SKELETON_META_RADIUS = 6.dp

/** No local match yet and the catalog is still looking: the heading and the placeholder rows alone. */
@Composable
internal fun CatalogOnlyLoading() {
    Column(Modifier.padding(horizontal = VytaSpacing.L)) {
        CatalogHeading(stringResource(R.string.search_catalog_heading_loading))
        CatalogSkeleton()
    }
}

/** "Нет сети — ищем только среди сохранённых": a statement, not an error. */
@Composable
internal fun OfflineHint(modifier: Modifier = Modifier) {
    StatusLine(R.drawable.ic_ph_wifi_slash, stringResource(R.string.search_catalog_offline_hint), modifier)
}

/** "Каталог сейчас недоступен, показываем сохранённые": calm text only, as on the board. */
@Composable
internal fun PausedHint(modifier: Modifier = Modifier) {
    StatusLine(null, stringResource(R.string.search_catalog_paused), modifier)
}

@Composable
private fun StatusLine(
    icon: Int?,
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HINT_GAP),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(IconSize), colors.sec)
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.sec)
    }
}

private val HINT_GAP = 10.dp

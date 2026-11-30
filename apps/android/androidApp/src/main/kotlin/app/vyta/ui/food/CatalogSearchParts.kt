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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val RowMinHeight = 64.dp
private val IconSize = 20.dp
private val HintIcon = 18.dp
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
            item(key = "catalog-heading") { CatalogHeading(R.string.search_catalog_heading_loading) }
            item(key = "catalog-skeleton") { CatalogSkeleton() }
        }

        CatalogSearchState.Paused -> {
            item(key = "catalog-heading") { CatalogHeading(R.string.search_catalog_heading) }
            item(key = "catalog-paused") {
                StatusLine(R.drawable.ic_ph_info, stringResource(R.string.search_catalog_paused))
            }
        }

        is CatalogSearchState.Results -> {
            if (catalog.items.isNotEmpty()) {
                item(key = "catalog-heading") { CatalogHeading(R.string.search_catalog_heading) }
                itemsIndexed(catalog.items, key = { _, item -> "catalog-" + item.id }) { index, item ->
                    CatalogRow(item, rowShape(index, catalog.items.size), index == catalog.items.lastIndex, onEvent)
                }
            }
        }
    }
}

@Composable
private fun CatalogHeading(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleMedium,
        color = VytaTheme.colors.sec,
        modifier =
            Modifier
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
) {
    val colors = VytaTheme.colors
    val source =
        stringResource(if (item.fromOpenFoodFacts) R.string.source_open_food_facts else R.string.source_vyta_catalog)
    val meta = stringResource(R.string.search_catalog_row_meta, formatKcal(item.kcalPer100), source)
    // One line of meta; two when the text is scaled up far enough that it would otherwise be cut.
    val metaLines = if (LocalDensity.current.fontScale >= TWO_LINE_META_FONT_SCALE) 2 else 1
    Column(Modifier.background(colors.surf, shape).clip(shape)) {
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

/** Placeholder rows while the catalog answers; static (no pulsing) so "remove animations" is respected. */
@Composable
private fun CatalogSkeleton() {
    val colors = VytaTheme.colors
    val label = stringResource(R.string.search_catalog_loading)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .semantics {
                    contentDescription = label
                    liveRegion = LiveRegionMode.Polite
                },
    ) {
        repeat(SKELETON_ROWS) { index ->
            Column(
                modifier = Modifier.fillMaxWidth().height(SkeletonRowHeight).padding(horizontal = VytaSpacing.L),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterVertically),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(
                            SKELETON_NAME_WIDTH,
                        ).height(SKELETON_BAR)
                        .clip(VytaShapes.Chip)
                        .background(colors.surf2),
                )
                Box(
                    Modifier
                        .fillMaxWidth(
                            SKELETON_META_WIDTH,
                        ).height(SKELETON_BAR)
                        .clip(VytaShapes.Chip)
                        .background(colors.surf2),
                )
            }
            if (index < SKELETON_ROWS - 1) HorizontalDivider(color = colors.dockLine)
        }
    }
}

private const val SKELETON_NAME_WIDTH = 0.7f
private const val SKELETON_META_WIDTH = 0.45f
private val SKELETON_BAR = 14.dp

/** No local match yet and the catalog is still looking: the heading and the placeholder rows alone. */
@Composable
internal fun CatalogOnlyLoading() {
    Column(Modifier.padding(horizontal = VytaSpacing.L)) {
        CatalogHeading(R.string.search_catalog_heading_loading)
        CatalogSkeleton()
    }
}

/** "Нет сети — ищем только среди сохранённых": a statement, not an error. */
@Composable
internal fun OfflineHint(modifier: Modifier = Modifier) {
    StatusLine(R.drawable.ic_ph_wifi_slash, stringResource(R.string.search_catalog_offline_hint), modifier)
}

@Composable
private fun StatusLine(
    icon: Int,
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
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Icon(painterResource(icon), null, Modifier.size(HintIcon), colors.sec)
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.sec)
    }
}

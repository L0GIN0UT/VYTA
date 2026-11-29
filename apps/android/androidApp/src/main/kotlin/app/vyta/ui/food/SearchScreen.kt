@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.ListedKind
import app.vyta.shared.food.SearchTab
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.ui.components.VytaChipRow
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaRadioChip
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val SearchBoxBorder = 2.dp
private val RowMinHeight = 64.dp
private val StarSize = 16.dp
private val IconSize = 20.dp
private val StatusBadge = 56.dp

/**
 * Product search. Stateless: [state] comes from the ViewModel, every action goes out as an event or a callback.
 * [onOpenItem] opens the card of a food or recipe; [onManual] opens manual entry, prefilled with the query.
 */
@Composable
fun SearchScreen(
    state: SearchUiState,
    onEvent: (SearchEvent) -> Unit,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onManual: (String?) -> Unit,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
    requestFocus: Boolean = true,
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
        SearchBar(state.query, onEvent, onBack, requestFocus)
        SearchTabs(state.tab) { onEvent(SearchEvent.TabSelected(it)) }
        when (val content = state.content) {
            SearchContent.Loading -> Box(Modifier.fillMaxSize())
            is SearchContent.Results -> ResultsList(content, state.query, onEvent, onOpenItem, onManual, onScan)
            is SearchContent.Empty -> EmptyContent(content, onManual)
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    onEvent: (SearchEvent) -> Unit,
    onBack: () -> Unit,
    requestFocus: Boolean,
) {
    val colors = VytaTheme.colors
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(requestFocus) { if (requestFocus) focusRequester.requestFocus() }
    Row(
        modifier = Modifier.padding(start = VytaSpacing.S, end = VytaSpacing.L, top = VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        TapTarget(R.drawable.ic_ph_caret_left, stringResource(R.string.search_back), onBack)
        val searchLabel = stringResource(R.string.search_field_label)
        BasicTextField(
            value = query,
            onValueChange = { onEvent(SearchEvent.QueryChanged(it)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.ink),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            interactionSource = interaction,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag(FoodTags.SEARCH_FIELD)
                    .semantics { contentDescription = searchLabel },
            decorationBox = { inner ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = VytaSpacing.MinTouchTarget)
                            .clip(CircleShape)
                            .background(colors.surf)
                            .border(SearchBoxBorder, if (focused) colors.accent else colors.line, CircleShape)
                            .padding(start = VytaSpacing.M),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                ) {
                    Icon(painterResource(R.drawable.ic_ph_magnifying_glass), null, Modifier.size(IconSize), colors.sec)
                    Box(Modifier.weight(1f).padding(vertical = VytaSpacing.S)) {
                        if (query.isEmpty()) {
                            Text(
                                stringResource(R.string.search_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.sec,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    if (query.isNotEmpty()) {
                        TapTarget(R.drawable.ic_ph_x, stringResource(R.string.search_clear)) {
                            onEvent(SearchEvent.ClearQuery)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun TapTarget(
    icon: Int,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(IconSize + 4.dp), VytaTheme.colors.ink)
    }
}

@Composable
private fun SearchTabs(selected: SearchTab, onSelect: (SearchTab) -> Unit) {
    val labels =
        listOf(
            SearchTab.ALL to R.string.search_tab_all,
            SearchTab.RECENT to R.string.search_tab_recent,
            SearchTab.FAVORITES to R.string.search_tab_favorites,
            SearchTab.RECIPES to R.string.search_tab_recipes,
        )
    val groupLabel = stringResource(R.string.search_tabs_label)
    VytaChipRow(
        modifier =
            Modifier
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                .semantics { contentDescription = groupLabel },
    ) {
        labels.forEachIndexed { index, (tab, label) ->
            VytaRadioChip(
                text = stringResource(label),
                selected = tab == selected,
                onClick = { onSelect(tab) },
                modifier = Modifier.testTag(FoodTags.tab(index)),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultsList(
    content: SearchContent.Results,
    query: String,
    onEvent: (SearchEvent) -> Unit,
    onOpenItem: (String) -> Unit,
    onManual: (String?) -> Unit,
    onScan: () -> Unit,
) {
    val items = content.items
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(FoodTags.SEARCH_LIST),
        contentPadding = PaddingValues(horizontal = VytaSpacing.L),
    ) {
        if (content.suggestsRecent) {
            item(key = "heading") {
                Text(
                    stringResource(R.string.search_recent_heading),
                    style = MaterialTheme.typography.titleMedium,
                    color = VytaTheme.colors.sec,
                    modifier =
                        Modifier
                            .padding(
                                vertical = VytaSpacing.S,
                                horizontal = VytaSpacing.Xs,
                            ).semantics { heading() },
                )
            }
        }
        itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
            ResultRow(item, rowShape(index, items.size), onOpenItem, onEvent)
        }
        item(key = "not-found") {
            NotFoundCard(
                onScan = onScan,
                onManual = { onManual(query.trim().ifEmpty { null }) },
                modifier = Modifier.padding(top = VytaSpacing.M, bottom = VytaSpacing.L).navigationBarsPadding(),
            )
        }
    }
}

private fun rowShape(index: Int, count: Int): Shape {
    val radius = VytaRadius.Card
    return when {
        count == 1 -> VytaShapes.Card
        index == 0 -> RoundedCornerShape(topStart = radius, topEnd = radius)
        index == count - 1 -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
        else -> RoundedCornerShape(0.dp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultRow(
    item: FoodListItem,
    shape: Shape,
    onOpenItem: (String) -> Unit,
    onEvent: (SearchEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    val favoriteAction =
        stringResource(if (item.isFavorite) R.string.search_favorite_remove else R.string.search_favorite_add)
    val subtitle =
        stringResource(
            R.string.search_row_subtitle,
            when {
                item.kind == ListedKind.RECIPE -> stringResource(R.string.search_recipe)
                else -> item.brand ?: stringResource(R.string.search_no_brand)
            },
            formatKcal(item.kcalPer100),
        )
    val canFavorite = item.kind == ListedKind.FOOD
    Column(Modifier.background(colors.surf, shape).clip(shape)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowMinHeight)
                    .testTag(FoodTags.SEARCH_ROW)
                    .combinedClickable(
                        onClick = { onOpenItem(item.id) },
                        onLongClick = if (canFavorite) ({ onEvent(SearchEvent.ToggleFavorite(item.id)) }) else null,
                        onLongClickLabel = favoriteAction.takeIf { canFavorite },
                        role = Role.Button,
                    ).semantics {
                        if (canFavorite) {
                            customActions =
                                listOf(
                                    CustomAccessibilityAction(favoriteAction) {
                                        onEvent(SearchEvent.ToggleFavorite(item.id))
                                        true
                                    },
                                )
                        }
                    }.padding(start = VytaSpacing.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).padding(vertical = VytaSpacing.S),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.isFavorite) {
                        Icon(
                            painterResource(R.drawable.ic_ph_star_fill),
                            stringResource(R.string.search_in_favorites),
                            Modifier.size(StarSize),
                            colors.accentText,
                        )
                    }
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.sec, maxLines = 2)
            }
            Box(
                modifier =
                    Modifier
                        .padding(horizontal = VytaSpacing.S)
                        .size(VytaSpacing.MinTouchTarget)
                        .clip(CircleShape)
                        .background(colors.accentSoft)
                        .clickable(role = Role.Button) { onOpenItem(item.id) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_ph_plus),
                    stringResource(R.string.search_add_description, item.name),
                    Modifier.size(IconSize),
                    colors.ink,
                )
            }
        }
        HorizontalDivider(color = colors.dockLine)
    }
}

@Composable
private fun NotFoundCard(
    onScan: () -> Unit,
    onManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .border(1.5.dp, colors.emptyLine, VytaShapes.Card)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.search_not_found_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.search_not_found_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaSecondaryButton(
                text = stringResource(R.string.search_scan),
                onClick = onScan,
                leadingIcon = R.drawable.ic_ph_barcode,
                modifier = Modifier.weight(1f),
            )
            VytaOutlineButton(
                text = stringResource(R.string.search_manual_short),
                onClick = onManual,
                leadingIcon = R.drawable.ic_ph_plus,
                modifier = Modifier.weight(1f).testTag(FoodTags.SEARCH_MANUAL),
            )
        }
    }
}

@Composable
private fun EmptyContent(content: SearchContent.Empty, onManual: (String?) -> Unit) {
    val (title, body, manualQuery) =
        when (content) {
            is SearchContent.Empty.NoMatches -> {
                Triple(
                    stringResource(R.string.search_nothing_title),
                    stringResource(R.string.search_nothing_body, content.query),
                    content.query,
                )
            }

            is SearchContent.Empty.NothingYet -> {
                val (titleRes, bodyRes) = content.tab.emptyTexts()
                Triple(stringResource(titleRes), stringResource(bodyRes), null)
            }
        }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = VytaSpacing.L).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        StatusBlock(title, body)
        if (content is SearchContent.Empty.NoMatches) ManualEntryCard(onClick = { onManual(manualQuery) })
    }
}

private fun SearchTab.emptyTexts(): Pair<Int, Int> =
    when (this) {
        SearchTab.ALL -> R.string.search_empty_all_title to R.string.search_empty_all_body
        SearchTab.RECENT -> R.string.search_empty_recent_title to R.string.search_empty_recent_body
        SearchTab.FAVORITES -> R.string.search_empty_favorites_title to R.string.search_empty_favorites_body
        SearchTab.RECIPES -> R.string.search_empty_recipes_title to R.string.search_empty_recipes_body
    }

@Composable
private fun StatusBlock(title: String, body: String) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = VytaSpacing.Xxl)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Box(
            Modifier.size(StatusBadge).clip(CircleShape).background(colors.surf2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_ph_magnifying_glass), null, Modifier.size(28.dp), colors.sec)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.sec,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun ManualEntryCard(onClick: () -> Unit) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .heightIn(min = RowMinHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .testTag(FoodTags.SEARCH_MANUAL)
                .padding(VytaSpacing.L),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Box(
            Modifier.size(VytaSpacing.MinTouchTarget).clip(CircleShape).background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_ph_plus), null, Modifier.size(IconSize), colors.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.search_manual_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.search_manual_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        Icon(painterResource(R.drawable.ic_ph_caret_right), null, Modifier.size(IconSize), colors.sec)
    }
}

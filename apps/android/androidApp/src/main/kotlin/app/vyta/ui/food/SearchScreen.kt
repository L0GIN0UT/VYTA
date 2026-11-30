@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.catalog.CatalogSearchState
import app.vyta.shared.diary.LastPortion
import app.vyta.shared.food.FoodListItem
import app.vyta.shared.food.ListedKind
import app.vyta.shared.food.SearchTab
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.ui.components.FitRow
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.messages.VytaSnackbarHost
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.delay

private val SearchBoxBorder = 2.dp
private val TabBorder = 1.5.dp
private val RowMinHeight = 64.dp
private val IconSize = 20.dp
private val StatusBadge = 64.dp
private val QuickAddCircle = 36.dp
private val StatusIcon = 30.dp
private val SkeletonHeight = 64.dp
private const val SKELETON_DELAY_MILLIS = 150L
private const val SKELETON_ROWS = 4
private const val QUOTED_QUERY_LIMIT = 40
private const val SEPARATE_KCAL_FONT_SCALE = 1.5f
private const val SIDE_BY_SIDE_MIN_WIDTH_DP = 400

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
    snackbar: SnackbarHostState? = null,
) {
    var contextOpen by rememberSaveable { mutableStateOf(false) }
    Box(modifier = modifier.fillMaxSize()) {
        SearchBody(
            state,
            onEvent,
            onBack,
            onOpenItem,
            onManual,
            onScan,
            requestFocus,
            onContext = { contextOpen = true },
        )
        if (snackbar != null) {
            VytaSnackbarHost(
                state = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding(),
            )
        }
    }
    if (contextOpen) {
        SearchContextSheet(
            state = state,
            onChange = { slot, date -> onEvent(SearchEvent.ContextChanged(slot, date)) },
            onDismiss = { contextOpen = false },
        )
    }
}

@Composable
private fun SearchBody(
    state: SearchUiState,
    onEvent: (SearchEvent) -> Unit,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onManual: (String?) -> Unit,
    onScan: () -> Unit,
    requestFocus: Boolean,
    onContext: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).imePadding(),
    ) {
        SearchBar(state.query, onEvent, onBack, requestFocus)
        if (state.contextReady) {
            ContextChip(state, onContext)
        } else {
            Spacer(Modifier.height(VytaSpacing.MinTouchTarget + VytaSpacing.Xs))
        }
        SearchTabs(state.tab) { onEvent(SearchEvent.TabSelected(it)) }
        when (val content = state.content) {
            SearchContent.Loading -> {
                if (state.catalog is CatalogSearchState.Loading) CatalogOnlyLoading() else LoadingSkeleton()
            }

            is SearchContent.Results -> {
                ResultsList(content, state, onEvent, onOpenItem, onManual, onScan)
            }

            is SearchContent.Empty -> {
                EmptyContent(content, state.catalog, state.tab, onScan, onManual) {
                    onEvent(SearchEvent.TabSelected(SearchTab.ALL))
                }
            }
        }
    }
}

/** "Обед · сегодня": where the next tap logs to, always visible, one tap to change. */
@Composable
private fun ContextChip(state: SearchUiState, onClick: () -> Unit) {
    val colors = VytaTheme.colors
    val label = contextLabel(state)
    val description = stringResource(R.string.search_context_chip_description, label)
    Row(
        modifier =
            Modifier
                .padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.Xs)
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .background(colors.surf2)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = VytaSpacing.L, end = VytaSpacing.M)
                .semantics { contentDescription = description }
                .testTag(FoodTags.CONTEXT_CHIP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.ink)
        Icon(painterResource(R.drawable.ic_ph_caret_down), null, Modifier.size(IconSize - 4.dp), colors.sec)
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
        // The border and the clear button live outside the text field's own node, so the field's accessibility
        // node is only the text and the clear button is a separate control.
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(CircleShape)
                    .background(colors.surf)
                    .border(SearchBoxBorder, if (focused) colors.accent else colors.line, CircleShape)
                    .padding(start = VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            Icon(painterResource(R.drawable.ic_ph_magnifying_glass), null, Modifier.size(IconSize), colors.sec)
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
                    Box(Modifier.padding(vertical = VytaSpacing.S)) {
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
                },
            )
            if (query.isNotEmpty()) {
                TapTarget(R.drawable.ic_ph_x, stringResource(R.string.search_clear)) { onEvent(SearchEvent.ClearQuery) }
            }
        }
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

/** One scrolling row of tabs: at large fonts nothing wraps or clips, the row just scrolls. */
@Composable
private fun SearchTabs(selected: SearchTab, onSelect: (SearchTab) -> Unit) {
    val labels =
        listOf(
            SearchTab.ALL to R.string.search_tab_all,
            SearchTab.RECENT to R.string.search_tab_recent,
            SearchTab.FAVORITES to R.string.search_tab_favorites,
            // «Рецепты» returns when recipes can be created (roadmap); an empty tab only teaches a dead end.
        )
    val groupLabel = stringResource(R.string.search_tabs_label)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .semantics { contentDescription = groupLabel }
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        labels.forEachIndexed { index, (tab, label) ->
            TabChip(stringResource(label), tab == selected, { onSelect(tab) }, Modifier.testTag(FoodTags.tab(index)))
        }
    }
}

@Composable
private fun TabChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            modifier
                .defaultMinSize(minHeight = VytaSpacing.MinTouchTarget, minWidth = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .background(if (selected) colors.accent else Color.Transparent)
                .then(if (selected) Modifier else Modifier.border(TabBorder, colors.line, VytaShapes.Control))
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .padding(horizontal = VytaSpacing.M),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onAccent else colors.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun LoadingSkeleton() {
    // Local reads take a few milliseconds: a skeleton that appears at once would only flash.
    val visible by produceState(false) {
        delay(SKELETON_DELAY_MILLIS)
        value = true
    }
    if (visible) {
        Column(
            modifier = Modifier.padding(horizontal = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            repeat(SKELETON_ROWS) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(
                            SkeletonHeight,
                        ).clip(VytaShapes.Card)
                        .background(VytaTheme.colors.surf2),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultsList(
    content: SearchContent.Results,
    state: SearchUiState,
    onEvent: (SearchEvent) -> Unit,
    onOpenItem: (String) -> Unit,
    onManual: (String?) -> Unit,
    onScan: () -> Unit,
) {
    val items = content.items
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(FoodTags.SEARCH_LIST),
        contentPadding = PaddingValues(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.L),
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
        if (!content.suggestsRecent && items.isNotEmpty()) {
            item(key = "found-heading") {
                Text(
                    stringResource(R.string.search_found_heading, items.size),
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
            ResultRow(
                item = item,
                shape = rowShape(index, items.size),
                isLast = index == items.lastIndex,
                last = state.lastPortions[item.id].takeIf { content.suggestsRecent || state.tab == SearchTab.RECENT },
                state = state,
                onOpenItem = onOpenItem,
                onEvent = onEvent,
            )
        }
        catalogSection(state.catalog, onEvent)
        if (state.tab == SearchTab.ALL) {
            item(key = "not-found") {
                NotFoundCard(
                    onScan = onScan,
                    onManual = { onManual(state.query.trim().ifEmpty { null }) },
                    modifier = Modifier.padding(top = VytaSpacing.M).animateItem(),
                )
            }
        }
        // The last row (or the "not in the base" card) never ends up under the navigation bar.
        item(key = "bottom-inset") { Spacer(Modifier.navigationBarsPadding()) }
    }
}

internal fun rowShape(index: Int, count: Int): Shape {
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
    isLast: Boolean,
    last: LastPortion?,
    state: SearchUiState,
    onOpenItem: (String) -> Unit,
    onEvent: (SearchEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    val favoriteAction =
        stringResource(if (item.isFavorite) R.string.search_favorite_remove else R.string.search_favorite_add)
    // Null for a food without a brand: nothing is printed instead of "без бренда".
    val brand: String? =
        when {
            item.kind == ListedKind.RECIPE -> stringResource(R.string.search_recipe)
            else -> item.brand
        }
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
                // The star is the last character of the name, so it stays right after it however the name wraps.
                val favoriteLabel = stringResource(R.string.search_in_favorites)
                val star = colors.accentText
                Text(
                    text =
                        buildAnnotatedString {
                            append(item.name)
                            if (item.isFavorite) {
                                append(" ")
                                withStyle(SpanStyle(color = star)) { append("★") }
                            }
                        },
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.semantics {
                            if (item.isFavorite) contentDescription = "${item.name}, $favoriteLabel"
                        },
                )
                // The brand gives way (one line, ellipsis); the energy figure is never cut and, at large fonts, has
                // its own line.
                val separate = LocalDensity.current.fontScale >= SEPARATE_KCAL_FONT_SCALE
                val brandText: @Composable (Modifier) -> Unit = {
                    if (brand != null) {
                        Text(
                            brand,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.sec,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = it,
                        )
                    }
                }
                val kcalText = formatKcal(item.kcalPer100)
                if (last != null) {
                    Text(
                        lastPortionMeta(last, state.today),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                } else if (separate || brand == null) {
                    brandText(Modifier)
                    Text(
                        stringResource(R.string.search_row_kcal_line, kcalText),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                } else {
                    Row {
                        brandText(Modifier.weight(1f, fill = false))
                        Text(
                            stringResource(R.string.search_row_kcal, kcalText),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.sec,
                        )
                    }
                }
            }
            if (last != null) {
                QuickAddButton(
                    description = quickAddDescription(item, last, state),
                    onClick = { onEvent(SearchEvent.QuickAdd(item.id)) },
                )
            } else {
                Box(
                    Modifier.size(VytaSpacing.MinTouchTarget).padding(end = VytaSpacing.S),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_ph_caret_right), null, Modifier.size(IconSize), colors.sec)
                }
            }
        }
        if (!isLast) HorizontalDivider(color = colors.dockLine)
    }
}

/** The one-tap "+" of a recent row: the soft-accent circle inside a 48 dp target. */
@Composable
private fun QuickAddButton(description: String, onClick: () -> Unit) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .testTag(FoodTags.QUICK_ADD),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(QuickAddCircle).clip(CircleShape).background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_ph_plus), null, Modifier.size(IconSize), colors.accent)
        }
    }
}

@Composable
private fun NotFoundCard(
    onScan: () -> Unit,
    onManual: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.search_not_found_title),
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf2)
                .padding(VytaSpacing.L),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.search_not_found_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        val scan = stringResource(R.string.search_scan)
        val manual = stringResource(R.string.search_manual_short)
        // Side by side only when both labels fit on one line each and the screen is wide; never truncated.
        val wide = LocalConfiguration.current.screenWidthDp >= SIDE_BY_SIDE_MIN_WIDTH_DP
        val buttons: @Composable (Modifier) -> Unit = { m ->
            SoftAccentButton(text = scan, icon = R.drawable.ic_ph_barcode, onClick = onScan, modifier = m)
            VytaOutlineButton(
                text = manual,
                onClick = onManual,
                leadingIcon = R.drawable.ic_ph_plus,
                modifier = m.testTag(FoodTags.SEARCH_MANUAL),
            )
        }
        if (wide) {
            FitRow(horizontalGap = VytaSpacing.S, verticalGap = VytaSpacing.S) { buttons(Modifier) }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) { buttons(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun EmptyContent(
    content: SearchContent.Empty,
    catalog: CatalogSearchState,
    tab: SearchTab,
    onScan: () -> Unit,
    onManual: (String?) -> Unit,
    onEverywhere: () -> Unit,
) {
    val (title, body) =
        when (content) {
            is SearchContent.Empty.NoMatches -> {
                val quoted =
                    content.query.take(QUOTED_QUERY_LIMIT) + if (content.query.length > QUOTED_QUERY_LIMIT) "…" else ""
                val heading =
                    if (tab == SearchTab.ALL) {
                        stringResource(R.string.search_nothing_title, quoted)
                    } else {
                        stringResource(R.string.search_nothing_title_tab)
                    }
                heading to noMatchesBody(catalog, tab, quoted)
            }

            is SearchContent.Empty.NothingYet -> {
                val (titleRes, bodyRes) = content.tab.emptyTexts()
                stringResource(titleRes) to stringResource(bodyRes)
            }
        }
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VytaSpacing.L)
                .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.L),
    ) {
        when (catalog) {
            CatalogSearchState.Offline -> OfflineHint()
            CatalogSearchState.Paused, CatalogSearchState.Failed -> PausedHint()
            else -> Unit
        }
        StatusBlock(title, body)
        if (content is SearchContent.Empty.NoMatches && tab != SearchTab.ALL) {
            VytaOutlineButton(
                text = stringResource(R.string.search_everywhere),
                onClick = onEverywhere,
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.SEARCH_EVERYWHERE),
            )
        }
        if (content is SearchContent.Empty.NoMatches && tab == SearchTab.ALL) {
            NotFoundCard(
                onScan = onScan,
                onManual = { onManual(content.query.trim()) },
                title = stringResource(R.string.search_add_own_title),
            )
        }
    }
}

/** Why nothing was found depends on what could be asked: the catalog answered, was out of reach, or was not asked. */
@Composable
private fun noMatchesBody(
    catalog: CatalogSearchState,
    tab: SearchTab,
    quoted: String,
): String =
    when {
        tab != SearchTab.ALL -> {
            stringResource(R.string.search_nothing_body_tab)
        }

        catalog is CatalogSearchState.Offline -> {
            stringResource(R.string.search_nothing_body_offline)
        }

        catalog is CatalogSearchState.Paused || catalog is CatalogSearchState.Failed -> {
            stringResource(R.string.search_nothing_body_paused)
        }

        catalog is CatalogSearchState.Results -> {
            stringResource(R.string.search_nothing_body, quoted)
        }

        else -> {
            stringResource(R.string.search_nothing_body_idle)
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
        modifier = Modifier.fillMaxWidth().padding(top = VytaSpacing.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Box(Modifier.size(StatusBadge).clip(CircleShape).background(colors.surf), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_ph_magnifying_glass), null, Modifier.size(StatusIcon), colors.sec)
        }
        // Only the title is announced when the state appears; the body is read when the user reaches it.
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.sec, textAlign = TextAlign.Center)
    }
}

/** The scan button of the "not in the base" card: soft accent fill as in the mockup, 48 dp. */
@Composable
private fun SoftAccentButton(
    text: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Button)
                .background(colors.accentSoft)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(IconSize), colors.ink)
        Text(text, style = MaterialTheme.typography.labelLarge, color = colors.ink, maxLines = 1)
    }
}

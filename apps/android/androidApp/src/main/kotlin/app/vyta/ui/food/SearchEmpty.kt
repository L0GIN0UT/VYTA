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

private val IconSize = 20.dp
private val StatusBadge = 64.dp
private val StatusIcon = 30.dp
private const val QUOTED_QUERY_LIMIT = 40
private const val SIDE_BY_SIDE_MIN_WIDTH_DP = 400

// The "nothing here" half of the search: empty states and the "not found" card with its two ways out.

@Composable
internal fun NotFoundCard(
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
internal fun EmptyContent(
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

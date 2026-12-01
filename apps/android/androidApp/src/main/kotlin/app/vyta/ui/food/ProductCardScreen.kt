@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.food.LoggingDay
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.components.VytaSecondaryButton
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.nav.reportsBottomObstruction
import app.vyta.ui.onboarding.dayMonthText
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val IconSize = 24.dp
private val DayIconSize = 18.dp
private val DayBadgeHeight = 32.dp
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
    val largeFont = LocalDensity.current.fontScale >= COMPACT_FOOTER_FONT_SCALE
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
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Header(state, Modifier.padding(horizontal = VytaSpacing.Xs))
            state.source?.let { SourceChip(it, Modifier.padding(horizontal = VytaSpacing.Xs), state.medianCount) }
        }
        PortionPicker(state, onEvent)
        MealPicker(state, onEvent)
        PortionDetails(state, onEvent)
        state.sharing?.let { OwnSharingCard(it, onEvent, onEdit) }
        state.source?.let { SourceLine(it) }
        // At a very large font the error is part of the scrolling content, not of the pinned footer.
        if (largeFont) state.error?.let { CardError(it) }
    }
    BottomBar(state, onEvent, showError = !largeFont)
}

@Composable
private fun CardError(error: ProductCardError) {
    VytaBanner(
        text = stringResource(error.textRes()),
        tone = VytaBannerTone.Error,
        icon = R.drawable.ic_ph_warning_circle,
    )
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

/** The name, the brand and what 100 g are, quietly: the numbers that matter are in the portion below. */
@Composable
private fun Header(state: ProductCardUiState.Ready, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        // Four lines at most; the full name stays in the node's text for screen readers.
        Text(
            state.name,
            style = MaterialTheme.typography.headlineLarge,
            color = colors.ink,
            maxLines = NAME_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        val subtitle = state.brand ?: if (!state.canFavorite) stringResource(R.string.product_recipe_subtitle) else null
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
        }
        Text(per100Line(state), style = MaterialTheme.typography.bodySmall, color = colors.sec)
        state.loggingDay?.let { DayBadge(it) }
    }
}

@Composable
private fun per100Line(state: ProductCardUiState.Ready): String =
    stringResource(
        R.string.product_per100_line,
        formatKcal(state.per100.kcal),
        formatAmount(state.per100.protein),
        formatAmount(state.per100.fat),
        formatAmount(state.per100.carbs),
    )

/** "Вчера, 28 ноября": the entry will not go to today, said before the user reaches the button. */
@Composable
private fun DayBadge(day: LoggingDay) {
    val colors = VytaTheme.colors
    val date = dayMonthText(day.date)
    val text =
        when (day.daysFromToday) {
            -1 -> stringResource(R.string.product_day_yesterday, date)
            1 -> stringResource(R.string.product_day_tomorrow, date)
            else -> stringResource(R.string.product_day_other, date)
        }
    Row(
        modifier =
            Modifier
                .padding(top = VytaSpacing.S)
                .heightIn(min = DayBadgeHeight)
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(start = VytaSpacing.M - 2.dp, end = VytaSpacing.M)
                .testTag(FoodTags.PRODUCT_DAY),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ph_calendar), null, Modifier.size(DayIconSize), colors.sec)
        Text(text, style = MaterialTheme.typography.labelMedium, color = colors.ink)
    }
}

@Composable
private fun BottomBar(
    state: ProductCardUiState.Ready,
    onEvent: (ProductCardEvent) -> Unit,
    showError: Boolean,
) {
    val colors = VytaTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.surf).reportsBottomObstruction()) {
        Column(
            modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            if (showError) state.error?.let { CardError(it) }
            PortionFooter(state, onSave = { onEvent(ProductCardEvent.Save) })
        }
    }
}

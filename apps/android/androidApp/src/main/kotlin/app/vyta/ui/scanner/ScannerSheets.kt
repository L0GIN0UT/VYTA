@file:Suppress("TooManyFunctions") // one small composable per kind of sheet

package app.vyta.ui.scanner

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.presentation.scanner.ScannerEvent
import app.vyta.shared.presentation.scanner.ScannerSheet
import app.vyta.ui.components.VytaBottomSheet
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.components.vytaDashedBorder
import app.vyta.ui.food.FoodTags
import app.vyta.ui.food.PortionCard
import app.vyta.ui.food.SlotPicker
import app.vyta.ui.food.recordButtonText
import app.vyta.ui.food.textRes
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val TileSize = 56.dp
private val TileIconSize = 28.dp
private val ChipHeight = 32.dp
private val ChipIconSize = 18.dp
private val ProgressHeight = 6.dp
private const val NAME_MAX_LINES = 3
private const val FOUND_SHEET_MAX_SHARE = 0.65f
private const val FOUND_SHEET_ROOMY_SHARE = 0.9f
private const val SHORT_SCREEN_DP = 640
private const val LARGE_TEXT = 1.5f
private val FOUND_HEADER = 112.dp
private val FOUND_MIN_BODY = 280.dp
private const val LOOKING_MILLIS = 900
private const val LOOKING_BLOCK = 0.4f
private const val SECONDS_PER_MINUTE = 60

/** The answer for a read code, as a sheet over the scanner. Stateless: everything comes from [sheet]. */
@Composable
fun ScannerSheetHost(
    sheet: ScannerSheet,
    onEvent: (ScannerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sheet == ScannerSheet.None) return
    VytaBottomSheet(
        onDismiss = {
            onEvent(
                if (sheet is ScannerSheet.Looking) ScannerEvent.CancelLookup else ScannerEvent.DismissSheet,
            )
        },
        modifier = modifier.testTag(ScannerTags.SHEET),
    ) {
        ScannerSheetContent(sheet, onEvent)
    }
}

/** The inside of a sheet; separate from the host so previews and screenshot tests can show it inline. */
@Composable
fun ScannerSheetContent(sheet: ScannerSheet, onEvent: (ScannerEvent) -> Unit) {
    when (sheet) {
        ScannerSheet.None -> Unit
        is ScannerSheet.Looking -> LookingSheet(sheet, onEvent)
        is ScannerSheet.Found -> FoundSheet(sheet, onEvent)
        is ScannerSheet.NotFound -> NotFoundSheet(sheet, onEvent)
        is ScannerSheet.NeedsReview -> NeedsReviewSheet(sheet, onEvent)
        is ScannerSheet.Deferred -> DeferredSheet(sheet, onEvent)
        ScannerSheet.NotAProduct -> NotAProductSheet(onEvent)
        is ScannerSheet.RateLimited -> RateLimitedSheet(sheet, onEvent)
        is ScannerSheet.Failed -> FailedSheet(sheet, onEvent)
    }
}

/** One button of a message sheet. */
private class SheetAction(
    val text: String,
    val tag: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

@Composable
private fun LookingSheet(sheet: ScannerSheet.Looking, onEvent: (ScannerEvent) -> Unit) {
    MessageSheet(
        tag = ScannerTags.SHEET_LOOKING,
        icon = R.drawable.ic_ph_magnifying_glass,
        title = stringResource(R.string.scanner_looking_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_looking_body),
        primary = null,
        secondary =
            SheetAction(stringResource(R.string.scanner_cancel), ScannerTags.SHEET_SECONDARY, {
                onEvent(ScannerEvent.CancelLookup)
            }),
        busy = true,
    )
}

@Composable
private fun NotFoundSheet(sheet: ScannerSheet.NotFound, onEvent: (ScannerEvent) -> Unit) {
    // "Сфотографировать этикетку" joins these two actions with the label photo feature (roadmap 4.7).
    MessageSheet(
        tag = ScannerTags.SHEET_NOT_FOUND,
        icon = R.drawable.ic_ph_barcode,
        tile = TileStyle.Dashed,
        title = stringResource(R.string.scanner_not_found_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_not_found_body),
        primary = enterManually(onEvent),
        secondary = scanNext(onEvent),
    )
}

@Composable
private fun NeedsReviewSheet(sheet: ScannerSheet.NeedsReview, onEvent: (ScannerEvent) -> Unit) {
    MessageSheet(
        tag = ScannerTags.SHEET_REVIEW,
        icon = R.drawable.ic_ph_info,
        tile = TileStyle.Dashed,
        title = stringResource(R.string.scanner_review_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_review_body),
        primary =
            SheetAction(
                stringResource(R.string.scanner_review_action),
                ScannerTags.SHEET_PRIMARY,
                { onEvent(ScannerEvent.EnterFoodManually) },
            ),
        secondary = scanNext(onEvent),
    )
}

@Composable
private fun DeferredSheet(sheet: ScannerSheet.Deferred, onEvent: (ScannerEvent) -> Unit) {
    val (title, body) =
        when (sheet.reason) {
            DeferReason.OFFLINE -> R.string.scanner_deferred_title to R.string.scanner_deferred_body
            DeferReason.RETRY_SOON -> R.string.scanner_deferred_soon_title to R.string.scanner_deferred_soon_body
            DeferReason.OWN_FOOD -> R.string.scanner_deferred_own_title to R.string.scanner_deferred_own_body
        }
    // The product already exists (it is the user's own): typing it in again would only make a duplicate.
    val canTypeIn = sheet.reason != DeferReason.OWN_FOOD
    MessageSheet(
        tag = ScannerTags.SHEET_DEFERRED,
        icon = R.drawable.ic_ph_cloud_arrow_up,
        tile = TileStyle.Neutral,
        title = stringResource(title),
        code = sheet.code,
        body = stringResource(body),
        primary = scanNext(onEvent, ScannerTags.SHEET_PRIMARY),
        secondary = if (canTypeIn) enterManually(onEvent, ScannerTags.SHEET_SECONDARY) else null,
    )
}

@Composable
private fun NotAProductSheet(onEvent: (ScannerEvent) -> Unit) {
    MessageSheet(
        tag = ScannerTags.SHEET_NOT_PRODUCT,
        icon = R.drawable.ic_ph_barcode,
        tile = TileStyle.Dashed,
        title = stringResource(R.string.scanner_not_product_title),
        code = null,
        body = stringResource(R.string.scanner_not_product_body),
        primary =
            SheetAction(
                stringResource(R.string.scanner_scan_again),
                ScannerTags.SHEET_PRIMARY,
                { onEvent(ScannerEvent.DismissSheet) },
            ),
        secondary =
            SheetAction(
                stringResource(R.string.scanner_manual),
                ScannerTags.SHEET_SECONDARY,
                {
                    onEvent(ScannerEvent.DismissSheet)
                    onEvent(ScannerEvent.OpenManualCode)
                },
            ),
    )
}

@Composable
private fun RateLimitedSheet(sheet: ScannerSheet.RateLimited, onEvent: (ScannerEvent) -> Unit) {
    val ready = sheet.secondsLeft <= 0
    MessageSheet(
        tag = ScannerTags.SHEET_RATE_LIMITED,
        icon = R.drawable.ic_ph_clock,
        title = stringResource(R.string.scanner_rate_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_rate_body),
        primary = enterManually(onEvent),
        secondary =
            SheetAction(
                text =
                    if (ready) {
                        stringResource(R.string.scanner_retry)
                    } else {
                        stringResource(R.string.scanner_rate_retry_in, countdownText(sheet.secondsLeft))
                    },
                tag = ScannerTags.SHEET_SECONDARY,
                onClick = { onEvent(ScannerEvent.RetryLookup) },
                enabled = ready,
            ),
    )
}

@Composable
private fun FailedSheet(sheet: ScannerSheet.Failed, onEvent: (ScannerEvent) -> Unit) {
    MessageSheet(
        tag = ScannerTags.SHEET_FAILED,
        icon = R.drawable.ic_ph_warning_circle,
        tile = TileStyle.Error,
        title = stringResource(R.string.scanner_failed_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_failed_body),
        primary =
            SheetAction(
                stringResource(R.string.scanner_retry),
                ScannerTags.SHEET_PRIMARY,
                { onEvent(ScannerEvent.RetryLookup) },
            ),
        secondary = enterManually(onEvent, ScannerTags.SHEET_SECONDARY),
    )
}

@Composable
private fun enterManually(onEvent: (ScannerEvent) -> Unit, tag: String = ScannerTags.SHEET_PRIMARY) =
    SheetAction(stringResource(R.string.scanner_enter_manually), tag, { onEvent(ScannerEvent.EnterFoodManually) })

@Composable
private fun scanNext(onEvent: (ScannerEvent) -> Unit, tag: String = ScannerTags.SHEET_SECONDARY) =
    SheetAction(stringResource(R.string.scanner_scan_next), tag, { onEvent(ScannerEvent.DismissSheet) })

/** "0:30": the minutes and zero-padded seconds, as the mockup prints the pause. */
internal fun countdownText(seconds: Int): String {
    val clamped = seconds.coerceAtLeast(0)
    return "${clamped / SECONDS_PER_MINUTE}:${(clamped % SECONDS_PER_MINUTE).toString().padStart(2, '0')}"
}

/** Icon tile + title + code, a sentence, up to two buttons: the shape of every sheet that is not a found product. */
@Composable
@Suppress("LongParameterList") // the parts of one layout
private fun MessageSheet(
    tag: String,
    @DrawableRes icon: Int,
    title: String,
    code: String?,
    body: String,
    primary: SheetAction?,
    secondary: SheetAction?,
    tile: TileStyle = TileStyle.Accent,
    busy: Boolean = false,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M, bottom = VytaSpacing.Xl)
                .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon, tile)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                code?.let { CodeLine(it) }
            }
        }
        if (busy) {
            LookingBar(title)
        }
        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.sec)
        primary?.let {
            VytaPrimaryButton(it.text, it.onClick, Modifier.fillMaxWidth().testTag(it.tag), enabled = it.enabled)
        }
        secondary?.let {
            VytaOutlineButton(it.text, it.onClick, Modifier.fillMaxWidth().testTag(it.tag), enabled = it.enabled)
        }
    }
}

/**
 * "Ищем…": a block sliding along a track, as in the mockup. With animations off it stands still, so the bar is
 * still there but nothing moves. A progress bar for screen readers, named like the sheet.
 */
@Composable
private fun LookingBar(description: String) {
    val colors = VytaTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val phase =
        if (reduceMotion) {
            0f
        } else {
            val transition = rememberInfiniteTransition(label = "looking")
            transition
                .animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            tween(LOOKING_MILLIS, easing = FastOutSlowInEasing),
                            RepeatMode.Reverse,
                        ),
                    label = "slide",
                ).value
        }
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(ProgressHeight)
                .clip(VytaShapes.Chip)
                .background(colors.track)
                .semantics {
                    contentDescription = description
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
    ) {
        val block = maxWidth * LOOKING_BLOCK
        Box(
            Modifier
                .offset(x = (maxWidth - block) * phase)
                .width(block)
                .fillMaxHeight()
                .clip(VytaShapes.Chip)
                .background(colors.accent),
        )
    }
}

/** How the icon tile of a sheet looks: accent for progress, dashed for "not a thing", plain for waiting, error. */
internal enum class TileStyle { Accent, Dashed, Neutral, Error }

@Composable
private fun IconTile(
    @DrawableRes icon: Int,
    style: TileStyle,
) {
    val colors = VytaTheme.colors
    val look =
        when (style) {
            TileStyle.Accent -> Modifier.background(colors.accentSoft)
            TileStyle.Dashed -> Modifier.vytaDashedBorder(colors.hatch, VytaShapes.Button)
            TileStyle.Neutral, TileStyle.Error -> Modifier.background(colors.surf2)
        }
    val tint =
        when (style) {
            TileStyle.Accent -> colors.accentText
            TileStyle.Dashed, TileStyle.Neutral -> colors.sec
            TileStyle.Error -> colors.error
        }
    val edge =
        if (style == TileStyle.Neutral ||
            style == TileStyle.Error
        ) {
            Modifier.border(1.dp, colors.dockLine, VytaShapes.Button)
        } else {
            Modifier
        }
    Box(
        modifier =
            Modifier
                .size(TileSize)
                .clip(VytaShapes.Button)
                .then(look)
                .then(edge),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(TileIconSize))
    }
}

/** "Код 4607…": a screen reader spells the number digit by digit, not as a huge quantity. */
@Composable
private fun CodeLine(code: String) {
    val spoken = stringResource(R.string.scanner_code, code.toList().joinToString(" "))
    Text(
        stringResource(R.string.scanner_code, code),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}

/**
 * A found product: where it came from and its code, the name, the amount, the meal and the one button that logs it.
 * The amount and meal parts are the product card's own, so the two screens behave the same.
 */
@Composable
private fun FoundSheet(sheet: ScannerSheet.Found, onEvent: (ScannerEvent) -> Unit) {
    val colors = VytaTheme.colors
    val card = sheet.card
    val onCard: (ProductCardEvent) -> Unit = { onEvent(ScannerEvent.Card(it)) }
    val maxHeight = foundSheetMaxHeight()
    val scroll = rememberScrollState()
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M, bottom = VytaSpacing.Xl)
                .testTag(ScannerTags.SHEET_FOUND),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                card.source?.let { SourceBadge(it) }
                CodeLine(sheet.code)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    card.name,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = colors.ink,
                    maxLines = NAME_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                card.brand?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.sec) }
            }
            // On the light sheet the card's own colour would vanish into it: it takes the screen colour there.
            PortionCard(card, onCard, containerColor = if (colors.isDark) colors.surf else colors.bg)
            SlotPicker(card, onCard)
            card.error?.let {
                Text(stringResource(it.textRes()), style = MaterialTheme.typography.bodyMedium, color = colors.error)
            }
        }
        // A hairline above the pinned button tells that more of the sheet is hidden behind it.
        if (scroll.canScrollForward) HorizontalDivider(color = colors.dockLine)
        FoundActions(card, onEvent)
    }
}

/**
 * The found sheet takes at most about 65 % of the screen, so the camera stays visible, but never less than its header
 * plus room for the amount; on a short screen or at large text it may take 90 %.
 */
@Composable
private fun foundSheetMaxHeight(): Dp {
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val roomy =
        LocalConfiguration.current.screenHeightDp < SHORT_SCREEN_DP || LocalDensity.current.fontScale >= LARGE_TEXT
    val share = if (roomy) FOUND_SHEET_ROOMY_SHARE else FOUND_SHEET_MAX_SHARE
    return maxOf(screen * share, FOUND_HEADER + FOUND_MIN_BODY)
}

@Composable
private fun FoundActions(card: ProductCardUiState.Ready, onEvent: (ScannerEvent) -> Unit) {
    val slot = card.slots.firstOrNull { it.key == card.slotKey }
    val kcal = card.preview?.let { NumberFormat.integer(it.kcalRounded) } ?: "—"
    Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        VytaPrimaryButton(
            text = if (card.saving) stringResource(R.string.product_saving) else recordButtonText(slot, kcal),
            onClick = { onEvent(ScannerEvent.Card(ProductCardEvent.Save)) },
            enabled = card.preview != null && !card.saving,
            disabledReason = if (card.preview == null) stringResource(R.string.product_record_disabled) else null,
            modifier = Modifier.fillMaxWidth().testTag(FoodTags.PRODUCT_RECORD),
        )
        VytaTextButton(
            text = stringResource(R.string.scanner_found_details),
            onClick = { onEvent(ScannerEvent.OpenDetails) },
            modifier = Modifier.fillMaxWidth().testTag(ScannerTags.SHEET_DETAILS),
        )
    }
}

@Composable
private fun SourceBadge(source: CardSource) {
    val colors = VytaTheme.colors
    val label =
        when (source) {
            CardSource.OWN -> stringResource(R.string.scanner_found_own)

            CardSource.VYTA_CATALOG -> stringResource(R.string.source_vyta_catalog)

            // Reference foods and OFF medians have no GTIN, so a scan never finds them; the generic
            // catalog label is only a safe fallback for the exhaustive `when`.
            CardSource.REFERENCE, CardSource.OFF_MEDIAN -> stringResource(R.string.source_vyta_catalog)

            CardSource.OPEN_FOOD_FACTS -> stringResource(R.string.source_open_food_facts)
        }
    val icon = if (source == CardSource.OWN) R.drawable.ic_ph_user_circle else R.drawable.ic_ph_barcode
    Row(
        modifier =
            Modifier
                .heightIn(min = ChipHeight)
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .border(1.dp, colors.dockLine, VytaShapes.Control)
                .padding(start = 10.dp, end = VytaSpacing.M)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                }.testTag(FoodTags.SOURCE_CHIP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = colors.sec,
            modifier = Modifier.size(ChipIconSize),
        )
        Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = colors.ink)
    }
}

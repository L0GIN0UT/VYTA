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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.unit.dp
import app.vyta.R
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
        dashedIcon = true,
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
    MessageSheet(
        tag = ScannerTags.SHEET_DEFERRED,
        icon = R.drawable.ic_ph_cloud_arrow_up,
        title = stringResource(R.string.scanner_deferred_title),
        code = sheet.code,
        body = stringResource(R.string.scanner_deferred_body),
        primary = scanNext(onEvent, ScannerTags.SHEET_PRIMARY),
        secondary = enterManually(onEvent, ScannerTags.SHEET_SECONDARY),
    )
}

@Composable
private fun NotAProductSheet(onEvent: (ScannerEvent) -> Unit) {
    MessageSheet(
        tag = ScannerTags.SHEET_NOT_PRODUCT,
        icon = R.drawable.ic_ph_barcode,
        dashedIcon = true,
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
    dashedIcon: Boolean = false,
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
            IconTile(icon, dashedIcon)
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

@Composable
private fun IconTile(
    @DrawableRes icon: Int,
    dashed: Boolean,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .size(TileSize)
                .clip(VytaShapes.Button)
                .then(
                    if (dashed) {
                        Modifier.vytaDashedBorder(colors.hatch, VytaShapes.Button)
                    } else {
                        Modifier.background(colors.accentSoft)
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = if (dashed) colors.sec else colors.accentText,
            modifier = Modifier.size(TileIconSize),
        )
    }
}

@Composable
private fun CodeLine(code: String) {
    Text(
        stringResource(R.string.scanner_code, code),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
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
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = VytaSpacing.L, end = VytaSpacing.L, top = VytaSpacing.M, bottom = VytaSpacing.Xl)
                .testTag(ScannerTags.SHEET_FOUND),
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
        PortionCard(card, onCard)
        SlotPicker(card, onCard)
        card.error?.let {
            Text(stringResource(it.textRes()), style = MaterialTheme.typography.bodyMedium, color = colors.error)
        }
        FoundActions(card, onEvent)
    }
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
            CardSource.OPEN_FOOD_FACTS -> stringResource(R.string.source_open_food_facts)
        }
    val icon = if (source == CardSource.OWN) R.drawable.ic_ph_user_circle else R.drawable.ic_ph_barcode
    Row(
        modifier =
            Modifier
                .heightIn(min = ChipHeight)
                .clip(VytaShapes.Control)
                .background(colors.surf2)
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

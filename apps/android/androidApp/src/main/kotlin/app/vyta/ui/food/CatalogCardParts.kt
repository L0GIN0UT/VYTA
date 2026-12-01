@file:Suppress("TooManyFunctions") // small private composables, one per part of the screen

package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ShareAction
import app.vyta.shared.presentation.food.SharingDialog
import app.vyta.shared.presentation.food.SharingState
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val BadgeSize = 36.dp
private val BadgeIcon = 20.dp
private val SmallIcon = 18.dp
private val ChipHeight = 32.dp
private val CardInsetStart = 12.dp
private val CardInsetEnd = 14.dp
private val StatusGap = 4.dp
private val OFF_INSET = 4.dp
private val CHIP_TEXT = 13.sp
private val EDIT_TEXT = 14.sp
private val CHIP_CORNER = 16.dp
private val CHIP_PAD_V = 6.dp
private val ICON_NUDGE = 1.dp

/** "Каталог VYTA" / "Open Food Facts": where the data of a catalog food comes from. Not shown for own foods. */
@Composable
internal fun SourceChip(
    source: CardSource,
    modifier: Modifier = Modifier,
    medianCount: Int? = null,
) {
    val count = medianCount ?: 0
    val formatted = NumberFormat.integer(count)
    val label =
        when (source) {
            CardSource.OPEN_FOOD_FACTS -> {
                stringResource(R.string.source_open_food_facts)
            }

            CardSource.VYTA_CATALOG -> {
                stringResource(R.string.source_vyta_catalog)
            }

            CardSource.REFERENCE -> {
                stringResource(R.string.source_vyta_reference)
            }

            CardSource.OFF_MEDIAN -> {
                pluralStringResource(R.plurals.source_off_median, count, formatted)
            }

            CardSource.OWN -> {
                return
            }
        }
    val icon =
        when (source) {
            CardSource.REFERENCE -> R.drawable.ic_ph_seal_check
            CardSource.OFF_MEDIAN -> R.drawable.ic_ph_chart_bar
            else -> R.drawable.ic_ph_barcode
        }
    val colors = VytaTheme.colors
    val spoken =
        if (source == CardSource.OFF_MEDIAN) {
            pluralStringResource(R.plurals.source_off_median_spoken, count, formatted)
        } else {
            stringResource(R.string.source_spoken, label)
        }
    Row(
        modifier =
            modifier
                .heightIn(min = ChipHeight)
                .clip(RoundedCornerShape(CHIP_CORNER))
                .background(colors.surf2)
                .padding(start = VytaSpacing.S + 2.dp, end = VytaSpacing.M, top = CHIP_PAD_V, bottom = CHIP_PAD_V)
                .semantics(mergeDescendants = true) { contentDescription = spoken }
                .testTag(FoodTags.SOURCE_CHIP),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Top-aligned: when a long label wraps, the icon stays next to the first line.
        Icon(painterResource(icon), null, Modifier.size(SmallIcon).padding(top = ICON_NUDGE), colors.sec)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = CHIP_TEXT, fontWeight = FontWeight.Bold),
            color = colors.ink,
        )
    }
}

/** The ODbL credit that Open Food Facts data requires. */
@Composable
internal fun OffAttribution(modifier: Modifier = Modifier, median: Boolean = false) {
    Text(
        stringResource(if (median) R.string.source_off_median_attribution else R.string.source_off_attribution),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = modifier.padding(horizontal = OFF_INSET).testTag(FoodTags.OFF_ATTRIBUTION),
    )
}

/**
 * Status of an own food in the shared catalog, below "Подробнее": a compact row (icon and status), what happens
 * next, and the one action that fits (offer, withdraw, remove).
 */
@Composable
internal fun OwnSharingCard(
    sharing: SharingState,
    onEvent: (ProductCardEvent) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val look = sharing.look()
    val statusText = stringResource(look.label)
    val spokenStatus = stringResource(R.string.share_status_spoken, statusText)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .padding(start = CardInsetStart, end = CardInsetEnd, top = VytaSpacing.S, bottom = VytaSpacing.S)
                .semantics { isTraversalGroup = true }
                .testTag(FoodTags.SHARE_CARD),
        verticalArrangement = Arrangement.spacedBy(StatusGap),
    ) {
        Row(
            modifier = Modifier.heightIn(min = VytaSpacing.MinTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(BadgeSize).clip(CircleShape).background(look.badge(colors.surf2, colors.accentSoft)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(look.icon),
                    null,
                    Modifier.size(BadgeIcon),
                    look.tint(colors.sec, colors.accentText, colors.error),
                )
            }
            Text(
                statusText,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                color = colors.ink,
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = spokenStatus
                            liveRegion = LiveRegionMode.Polite
                        }.testTag(FoodTags.SHARE_STATUS),
            )
        }
        if (sharing.queued) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 2.dp).semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Icon(painterResource(R.drawable.ic_ph_clock), null, Modifier.size(SmallIcon), colors.sec)
                Text(
                    stringResource(R.string.share_queued_offline),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                )
            }
        }
        look.explanation?.let { text ->
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier = Modifier.padding(start = 2.dp),
            )
        }
        if (sharing.canEdit) EditLink(onEdit)
        sharing.action?.let { action ->
            VytaOutlineButton(
                text = stringResource(action.label()),
                onClick = { onEvent(action.event()) },
                modifier = Modifier.fillMaxWidth().testTag(FoodTags.SHARE_ACTION),
            )
        }
    }
}

@Composable
private fun EditLink(onEdit: () -> Unit) {
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clickable(role = Role.Button, onClick = onEdit)
                .padding(start = 2.dp)
                .testTag(FoodTags.SHARE_EDIT),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            stringResource(R.string.share_edit),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = EDIT_TEXT, fontWeight = FontWeight.SemiBold),
            color = VytaTheme.colors.accentText,
        )
    }
}

/** Icon, label and the line under the status for one state of an own food. */
private class SharingLook(
    val icon: Int,
    val label: Int,
    val explanation: Int?,
    val tone: Tone,
) {
    enum class Tone { Neutral, Positive, Error }

    fun badge(neutral: Color, positive: Color): Color = if (tone == Tone.Positive) positive else neutral

    fun tint(
        neutral: Color,
        positive: Color,
        error: Color,
    ): Color =
        when (tone) {
            Tone.Neutral -> neutral
            Tone.Positive -> positive
            Tone.Error -> error
        }
}

private fun SharingState.look(): SharingLook =
    when {
        // Offered while offline: it still reads as private until the request really went out.
        queued -> {
            SharingLook(R.drawable.ic_ph_user_circle, R.string.share_status_private, null, SharingLook.Tone.Neutral)
        }

        else -> {
            when (status) {
                FoodStatus.PRIVATE -> {
                    SharingLook(
                        R.drawable.ic_ph_user_circle,
                        R.string.share_status_private,
                        null,
                        SharingLook.Tone.Neutral,
                    )
                }

                FoodStatus.PENDING -> {
                    SharingLook(R.drawable.ic_ph_clock, R.string.share_status_pending, null, SharingLook.Tone.Neutral)
                }

                FoodStatus.APPROVED -> {
                    SharingLook(
                        R.drawable.ic_ph_check_circle,
                        R.string.share_status_approved,
                        R.string.share_edit_approved_note,
                        SharingLook.Tone.Positive,
                    )
                }

                FoodStatus.REJECTED -> {
                    SharingLook(
                        R.drawable.ic_ph_warning_circle,
                        R.string.share_status_rejected,
                        R.string.share_rejected_hint,
                        SharingLook.Tone.Error,
                    )
                }

                FoodStatus.HIDDEN -> {
                    SharingLook(
                        R.drawable.ic_ph_eye_slash,
                        R.string.share_status_hidden,
                        R.string.share_hidden_hint,
                        SharingLook.Tone.Neutral,
                    )
                }
            }
        }
    }

private fun ShareAction.label(): Int =
    when (this) {
        ShareAction.OFFER -> R.string.share_action_offer
        ShareAction.WITHDRAW_REQUEST -> R.string.share_action_withdraw_request
        ShareAction.REMOVE_FROM_CATALOG -> R.string.share_action_remove
    }

private fun ShareAction.event(): ProductCardEvent =
    when (this) {
        ShareAction.OFFER -> ProductCardEvent.OfferToCatalog
        ShareAction.WITHDRAW_REQUEST, ShareAction.REMOVE_FROM_CATALOG -> ProductCardEvent.WithdrawFromCatalog
    }

/** The consent before offering and the confirmation before taking an approved food back. */
@Composable
internal fun SharingDialogs(dialog: SharingDialog?, onEvent: (ProductCardEvent) -> Unit) {
    if (dialog == null) return
    val confirm =
        VytaDialogAction(stringResource(dialog.confirmLabel())) { onEvent(ProductCardEvent.ConfirmSharingDialog) }
    val dismiss = { onEvent(ProductCardEvent.DismissSharingDialog) }
    val title = stringResource(dialog.title())
    val message = stringResource(dialog.body())
    when (dialog) {
        SharingDialog.CONSENT_OFFER -> {
            VytaConfirmDialog(
                title = title,
                message = message,
                onDismiss = dismiss,
                primary = confirm,
                cancel = VytaDialogAction(stringResource(R.string.share_consent_cancel), dismiss),
                modifier = Modifier.testTag(FoodTags.SHARE_DIALOG),
            )
        }

        // Taking a food back is the step that is hard to undo: keeping it is the filled, safe choice.
        SharingDialog.CONFIRM_REMOVE -> {
            VytaConfirmDialog(
                title = title,
                message = message,
                onDismiss = dismiss,
                primary = VytaDialogAction(stringResource(R.string.share_remove_keep), dismiss),
                destructive = confirm,
                modifier = Modifier.testTag(FoodTags.SHARE_DIALOG),
            )
        }
    }
}

private fun SharingDialog.title(): Int =
    when (this) {
        SharingDialog.CONSENT_OFFER -> R.string.share_consent_title
        SharingDialog.CONFIRM_REMOVE -> R.string.share_remove_title
    }

private fun SharingDialog.body(): Int =
    when (this) {
        SharingDialog.CONSENT_OFFER -> R.string.share_consent_body
        SharingDialog.CONFIRM_REMOVE -> R.string.share_remove_body
    }

private fun SharingDialog.confirmLabel(): Int =
    when (this) {
        SharingDialog.CONSENT_OFFER -> R.string.share_consent_confirm
        SharingDialog.CONFIRM_REMOVE -> R.string.share_remove_confirm
    }

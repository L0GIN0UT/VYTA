package app.vyta.ui.profile

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.profile.LastSyncAge
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.presentation.profile.SyncNotice
import app.vyta.shared.presentation.profile.SyncSectionState
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaSpinAngle

private val BadgeSize = 40.dp
private val BadgeIconSize = 24.dp
private val RowIcon = 24.dp
private val RowMinHeight = 56.dp
private val QuietSpinnerSize = 18.dp
private val CardBorder = 1.5.dp

/** What the button of the sync row does. */
internal enum class SyncAction { Check, Send, RetryFailed }

/**
 * The sync status of the profile: a quiet 56 dp row while all is well (sent, waiting for the network, or only
 * waiting to be sent), a full card with its own button only when something needs the user (refused or parked
 * changes). [section] is null until the first status is known: a neutral row without actions, never a guess.
 */
@Composable
internal fun SyncStatus(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    val section = state.sync.takeIf { state.loaded }
    val busy = state.syncing || state.retrying
    val onAction: (SyncAction) -> Unit = { action ->
        onEvent(if (action == SyncAction.RetryFailed) ProfileEvent.RetryFailed else ProfileEvent.SyncNow)
    }
    when (section) {
        is SyncSectionState.Failed, is SyncSectionState.Rejected -> {
            SyncFullCard(section, busy, state.syncNotice, onAction)
        }

        else -> {
            SyncRow(section, busy, state.syncNotice, onAction)
        }
    }
}

@Composable
private fun ageText(age: LastSyncAge): String =
    when (age) {
        LastSyncAge.Never -> {
            stringResource(R.string.sync_last_send_never)
        }

        LastSyncAge.JustNow -> {
            stringResource(R.string.sync_last_send, stringResource(R.string.sync_ago_now))
        }

        is LastSyncAge.Minutes -> {
            stringResource(
                R.string.sync_last_send,
                pluralStringResource(R.plurals.sync_ago_minutes, age.count, age.count),
            )
        }

        is LastSyncAge.Hours -> {
            stringResource(
                R.string.sync_last_send,
                pluralStringResource(R.plurals.sync_ago_hours, age.count, age.count),
            )
        }

        is LastSyncAge.Days -> {
            stringResource(R.string.sync_last_send, pluralStringResource(R.plurals.sync_ago_days, age.count, age.count))
        }
    }

/** "5 мин назад" without the sentence around it, for "Отправлено · 5 мин назад". */
@Composable
private fun agoText(age: LastSyncAge): String =
    when (age) {
        LastSyncAge.Never, LastSyncAge.JustNow -> stringResource(R.string.sync_ago_now)
        is LastSyncAge.Minutes -> pluralStringResource(R.plurals.sync_ago_minutes, age.count, age.count)
        is LastSyncAge.Hours -> pluralStringResource(R.plurals.sync_ago_hours, age.count, age.count)
        is LastSyncAge.Days -> pluralStringResource(R.plurals.sync_ago_days, age.count, age.count)
    }

@Composable
private fun SyncSectionState?.rowText(): String =
    when (this) {
        null -> {
            stringResource(R.string.sync_row_loading)
        }

        is SyncSectionState.Synced -> {
            if (lastSync == LastSyncAge.Never) {
                stringResource(R.string.sync_row_never)
            } else {
                stringResource(R.string.sync_row_ok, agoText(lastSync))
            }
        }

        is SyncSectionState.Pending -> {
            pluralStringResource(R.plurals.sync_row_pending, count, count)
        }

        is SyncSectionState.Offline -> {
            if (unsynced > 0) {
                pluralStringResource(R.plurals.sync_row_offline, unsynced, unsynced)
            } else {
                stringResource(R.string.sync_row_offline_none)
            }
        }

        is SyncSectionState.Failed -> {
            pluralStringResource(R.plurals.sync_card_failed_title, count, count)
        }

        is SyncSectionState.Rejected -> {
            pluralStringResource(R.plurals.sync_card_rejected_title, count, count)
        }
    }

@Composable
private fun SyncRow(
    section: SyncSectionState?,
    busy: Boolean,
    notice: SyncNotice?,
    onAction: (SyncAction) -> Unit,
) {
    val colors = VytaTheme.colors
    val icon =
        when (section) {
            is SyncSectionState.Synced -> R.drawable.ic_ph_cloud_check
            is SyncSectionState.Offline -> R.drawable.ic_ph_wifi_slash
            else -> R.drawable.ic_ph_cloud_arrow_up
        }
    Column(modifier = Modifier.testTag(ProfileTags.SYNC_CARD)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowMinHeight)
                    .padding(start = VytaSpacing.L, end = VytaSpacing.S, top = VytaSpacing.S, bottom = VytaSpacing.S),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (section is SyncSectionState.Synced) colors.accentText else colors.sec,
                modifier = Modifier.size(RowIcon),
            )
            Text(
                text = section.rowText(),
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
            val action =
                when (section) {
                    is SyncSectionState.Synced -> SyncAction.Check
                    is SyncSectionState.Pending -> SyncAction.Send
                    else -> null
                }
            if (action != null) SyncRowButton(action, busy, onAction)
        }
        SyncNoticeText(
            notice,
            Modifier.padding(start = VytaSpacing.L, end = VytaSpacing.L, bottom = VytaSpacing.S),
        )
    }
}

@Composable
private fun SyncRowButton(
    action: SyncAction,
    busy: Boolean,
    onAction: (SyncAction) -> Unit,
) {
    val colors = VytaTheme.colors
    val label = stringResource(if (action == SyncAction.Send) R.string.sync_row_send else R.string.sync_row_refresh)
    val modifier =
        Modifier
            .heightIn(min = VytaSpacing.MinTouchTarget)
            .clip(VytaShapes.Button)
            .testTag(ProfileTags.SYNC_PRIMARY)
    if (busy) {
        val angle = rememberVytaSpinAngle()
        // In place of the refresh arrow the spinner takes the arrow's box and size, so nothing moves or shrinks.
        val refresh = action != SyncAction.Send
        Box(
            modifier.padding(if (refresh) PaddingValues(VytaSpacing.M) else PaddingValues(horizontal = VytaSpacing.M)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_spinner),
                contentDescription = stringResource(R.string.sync_syncing),
                tint = colors.accentText,
                modifier =
                    Modifier
                        .size(if (refresh) RowIcon else QuietSpinnerSize)
                        .graphicsLayer { rotationZ = angle.value },
            )
        }
    } else if (action == SyncAction.Send) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.onAccent,
            modifier =
                modifier
                    .background(colors.accent)
                    .clickable(role = Role.Button) { onAction(action) }
                    .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        )
    } else {
        Box(
            modifier = modifier.clickable(role = Role.Button) { onAction(action) }.padding(VytaSpacing.M),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_arrow_clockwise),
                contentDescription = label,
                tint = colors.accentText,
                modifier = Modifier.size(RowIcon),
            )
        }
    }
}

@Composable
private fun SyncFullCard(
    section: SyncSectionState,
    busy: Boolean,
    notice: SyncNotice?,
    onAction: (SyncAction) -> Unit,
) {
    val colors = VytaTheme.colors
    val rejected = section is SyncSectionState.Rejected

    @DrawableRes val icon = if (rejected) R.drawable.ic_ph_clock else R.drawable.ic_ph_warning_circle
    val border = if (rejected) colors.emptyLine else colors.error
    Column(
        modifier =
            Modifier
                .padding(horizontal = VytaSpacing.Screen)
                .padding(top = VytaSpacing.M)
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .border(BorderStroke(CardBorder, border), VytaShapes.Card)
                .padding(VytaSpacing.L)
                .testTag(ProfileTags.SYNC_CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            Box(
                modifier = Modifier.size(BadgeSize).clip(CircleShape).background(colors.surf2),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = if (rejected) colors.sec else colors.error,
                    modifier = Modifier.size(BadgeIconSize),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs), modifier = Modifier.weight(1f)) {
                Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    Text(text = section.rowText(), style = MaterialTheme.typography.titleMedium, color = colors.ink)
                    Text(
                        text =
                            stringResource(
                                if (rejected) R.string.sync_card_rejected_sub else R.string.sync_card_failed_sub,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                }
                if (section is SyncSectionState.Failed && section.parked > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.sync_card_parked_extra, section.parked, section.parked),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                }
                Text(text = ageText(section.lastSync), style = MaterialTheme.typography.bodySmall, color = colors.sec)
                SyncNoticeText(notice)
            }
        }
        if (!rejected) {
            VytaPrimaryButton(
                text = stringResource(if (busy) R.string.sync_syncing else R.string.sync_card_retry),
                onClick = { onAction(SyncAction.RetryFailed) },
                busyLabel = if (busy) stringResource(R.string.sync_syncing) else null,
                leadingIcon = R.drawable.ic_ph_arrow_clockwise,
                modifier = Modifier.fillMaxWidth().testTag(ProfileTags.SYNC_PRIMARY),
            )
        }
    }
}

/**
 * The result of a sync tap: eases in and out (height and opacity) instead of jumping, and keeps its last text while
 * it leaves. Static under "Remove animations".
 */
@Composable
private fun SyncNoticeText(notice: SyncNotice?, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    var shown by remember { mutableStateOf(notice) }
    if (notice != null) shown = notice
    AnimatedVisibility(
        visible = notice != null,
        enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
        exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically(),
    ) {
        shown?.let {
            Text(
                text = stringResource(it.textRes()),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.error,
                modifier = modifier,
            )
        }
    }
}

private fun SyncNotice.textRes(): Int =
    when (this) {
        SyncNotice.SYNC_FAILED -> R.string.sync_notice_failed
        SyncNotice.RETRY_FAILED -> R.string.sync_notice_retry_failed
    }

@Suppress("MagicNumber") // sample counts of the previews
@VytaPreviews
@VytaPhonePreviews
@Composable
private fun SyncStatusPreview() {
    val age = LastSyncAge.Minutes(5)
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            listOf(
                SyncSectionState.Synced(age),
                SyncSectionState.Synced(LastSyncAge.Never),
                SyncSectionState.Pending(3, age),
                SyncSectionState.Offline(3, age),
                SyncSectionState.Failed(3, 0, age),
                SyncSectionState.Failed(2, 1, age),
                SyncSectionState.Rejected(3, age),
            ).forEach { SyncStatus(ProfileUiState(loaded = true, sync = it), onEvent = {}) }
            SyncStatus(ProfileUiState(), onEvent = {})
        }
    }
}

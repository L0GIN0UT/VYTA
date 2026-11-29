package app.vyta.ui.profile

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import app.vyta.ui.components.VytaTextButton
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaSpinAngle

private val BadgeSize = 40.dp
private val BadgeIconSize = 24.dp
private val QuietSpinnerSize = 18.dp

private enum class SyncTone { Ok, Neutral, Quiet, Error }

private enum class SyncAction { SyncNow, Send, RetryFailed }

/** What the card shows for one [SyncSectionState]: text, icon and the one action it may offer. */
private data class SyncCardModel(
    val title: String,
    val sub: String,
    @DrawableRes val icon: Int,
    val tone: SyncTone,
    val action: SyncAction?,
    /** Second line about changes that wait for a newer app (only next to refused ones). */
    val extra: String? = null,
)

@Composable
private fun SyncSectionState.model(): SyncCardModel =
    when (this) {
        is SyncSectionState.Synced -> {
            SyncCardModel(
                stringResource(R.string.sync_title_ok),
                stringResource(if (lastSync == LastSyncAge.Never) R.string.sync_sub_never else R.string.sync_sub_ok),
                R.drawable.ic_ph_cloud_check,
                SyncTone.Ok,
                SyncAction.SyncNow,
            )
        }

        is SyncSectionState.Pending -> {
            SyncCardModel(
                stringResource(R.string.sync_title_pending, count),
                stringResource(R.string.sync_sub_pending),
                R.drawable.ic_ph_cloud_arrow_up,
                SyncTone.Neutral,
                SyncAction.Send,
            )
        }

        is SyncSectionState.Offline -> {
            SyncCardModel(
                stringResource(R.string.sync_title_offline),
                if (unsynced > 0) {
                    stringResource(R.string.sync_sub_offline_count, unsynced)
                } else {
                    stringResource(R.string.sync_sub_offline_none)
                },
                R.drawable.ic_ph_wifi_slash,
                SyncTone.Quiet,
                action = null,
            )
        }

        is SyncSectionState.Failed -> {
            SyncCardModel(
                stringResource(R.string.sync_title_failed, count),
                pluralStringResource(R.plurals.sync_sub_failed, count, count),
                R.drawable.ic_ph_warning_circle,
                SyncTone.Error,
                SyncAction.RetryFailed,
                extra = if (parked > 0) pluralStringResource(R.plurals.sync_sub_rejected, parked, parked) else null,
            )
        }

        // Nothing the user can do about these: no button, the text says who will send them.
        is SyncSectionState.Rejected -> {
            SyncCardModel(
                stringResource(R.string.sync_title_rejected, count),
                pluralStringResource(R.plurals.sync_sub_rejected, count, count),
                R.drawable.ic_ph_clock,
                SyncTone.Quiet,
                action = null,
            )
        }
    }

@Composable
internal fun SyncCard(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    SyncCardContent(
        section = state.sync.takeIf { state.loaded },
        syncing = state.syncing,
        retrying = state.retrying,
        notice = state.syncNotice,
        onAction = { action ->
            onEvent(if (action == SyncAction.RetryFailed) ProfileEvent.RetryFailed else ProfileEvent.SyncNow)
        },
    )
}

/** [section] is null until the first status is known: a neutral placeholder without actions, never a guess. */
@Composable
private fun SyncCardContent(
    section: SyncSectionState?,
    syncing: Boolean,
    retrying: Boolean,
    notice: SyncNotice?,
    onAction: (SyncAction) -> Unit,
) {
    val colors = VytaTheme.colors
    val model =
        section?.model()
            ?: SyncCardModel(
                stringResource(R.string.sync_title_loading),
                stringResource(R.string.sync_sub_never),
                R.drawable.ic_ph_cloud_arrow_up,
                SyncTone.Quiet,
                action = null,
            )
    ProfileCard(modifier = Modifier.testTag(ProfileTags.SYNC_CARD)) {
        Column(
            modifier =
                Modifier.padding(
                    start = VytaSpacing.L,
                    end = VytaSpacing.L,
                    top = VytaSpacing.M,
                    bottom = VytaSpacing.L,
                ),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
                StatusBadge(model.icon, model.tone)
                Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs), modifier = Modifier.weight(1f)) {
                    // Only the status itself is announced when it changes; the age and notices are read on demand.
                    Column(
                        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Text(text = model.title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                        Text(text = model.sub, style = MaterialTheme.typography.bodySmall, color = colors.sec)
                    }
                    if (model.extra != null) {
                        Text(text = model.extra, style = MaterialTheme.typography.bodySmall, color = colors.sec)
                    }
                    if (section != null) {
                        Text(
                            text = lastSyncText(section.lastSync),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.sec,
                        )
                    }
                    notice?.let {
                        Text(
                            text = stringResource(it.textRes()),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                }
            }
            model.action?.let { SyncButton(it, section is SyncSectionState.Synced, syncing || retrying, onAction) }
        }
    }
}

private fun SyncNotice.textRes(): Int =
    when (this) {
        SyncNotice.SYNC_FAILED -> R.string.sync_notice_failed
        SyncNotice.RETRY_FAILED -> R.string.sync_notice_retry_failed
    }

@Composable
private fun SyncButton(
    action: SyncAction,
    quiet: Boolean,
    busy: Boolean,
    onAction: (SyncAction) -> Unit,
) {
    val label = stringResource(if (busy) R.string.sync_syncing else action.labelRes())
    val modifier = Modifier.fillMaxWidth().testTag(ProfileTags.SYNC_PRIMARY)
    when {
        // The quiet button stays quiet while busy and keeps its height, so the card does not jump.
        busy && quiet -> {
            QuietBusyRow(label = label, modifier = modifier)
        }

        busy -> {
            PasswordBusyButton(label = label, modifier = modifier)
        }

        quiet -> {
            VytaTextButton(text = label, onClick = { onAction(action) }, modifier = modifier)
        }

        else -> {
            VytaPrimaryButton(
                text = label,
                onClick = { onAction(action) },
                modifier = modifier,
                leadingIcon = R.drawable.ic_ph_arrow_clockwise,
            )
        }
    }
}

@Composable
private fun QuietBusyRow(label: String, modifier: Modifier) {
    val colors = VytaTheme.colors
    val angle = rememberVytaSpinAngle()
    Row(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_spinner),
            contentDescription = null,
            tint = colors.accentText,
            modifier = Modifier.size(QuietSpinnerSize).graphicsLayer { rotationZ = angle.value },
        )
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.accentText)
    }
}

private fun SyncAction.labelRes(): Int =
    when (this) {
        SyncAction.SyncNow -> R.string.sync_action_now
        SyncAction.Send -> R.string.sync_action_send
        SyncAction.RetryFailed -> R.string.sync_action_retry
    }

@Composable
private fun StatusBadge(
    @DrawableRes icon: Int,
    tone: SyncTone,
) {
    val colors = VytaTheme.colors
    val (background, tint) =
        when (tone) {
            SyncTone.Ok -> colors.accentSoft to colors.accentText
            SyncTone.Neutral -> colors.surf2 to colors.ink
            SyncTone.Quiet -> colors.surf2 to colors.sec
            SyncTone.Error -> colors.surf2 to colors.error
        }
    Box(
        modifier = Modifier.size(BadgeSize).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(BadgeIconSize),
        )
    }
}

@Suppress("MagicNumber") // sample counts of the previews
@VytaPreviews
@Composable
private fun SyncCardPreview() {
    val age = LastSyncAge.Minutes(5)
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            listOf(
                SyncSectionState.Synced(age),
                SyncSectionState.Synced(LastSyncAge.Never),
                SyncSectionState.Pending(3, age),
                SyncSectionState.Offline(3, age),
                SyncSectionState.Failed(3, 0, age),
                SyncSectionState.Failed(2, 1, age),
                SyncSectionState.Rejected(3, LastSyncAge.Never),
            ).forEach { SyncCardContent(it, syncing = false, retrying = false, notice = null, onAction = {}) }
            SyncCardContent(null, syncing = false, retrying = false, notice = null, onAction = {})
            SyncCardContent(
                SyncSectionState.Pending(3, age),
                syncing = true,
                retrying = false,
                notice = SyncNotice.SYNC_FAILED,
                onAction = {},
            )
            SyncCardContent(
                SyncSectionState.Failed(3, 0, age),
                syncing = false,
                retrying = false,
                notice = SyncNotice.RETRY_FAILED,
                onAction = {},
            )
        }
    }
}

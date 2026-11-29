package app.vyta.ui.profile

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.profile.AccountInfo
import app.vyta.shared.presentation.profile.MaskedEmail
import app.vyta.shared.presentation.profile.ProfileEvent
import app.vyta.shared.presentation.profile.ProfileUiState
import app.vyta.shared.settings.ThemeMode
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val RowMinHeight = 64.dp
private val RowIconSize = 24.dp
private val ChevronSize = 20.dp
private val SegmentGap = 2.dp
private val SegmentPadding = 3.dp
private val SegmentMinHeight = 48.dp
private const val STACK_FONT_SCALE = 1.5f

// --- Settings -----------------------------------------------------------------------------------------------------

@Composable
internal fun SettingsCard(state: ProfileUiState, onEvent: (ProfileEvent) -> Unit) {
    ProfileCard {
        ThemePicker(state.themeMode) { onEvent(ProfileEvent.SelectTheme(it)) }
        HorizontalDivider(modifier = Modifier.padding(horizontal = VytaSpacing.L), color = VytaTheme.colors.emptyLine)
        SwitchRow(
            title = stringResource(R.string.profile_details_title),
            hint = stringResource(R.string.profile_details_hint),
            checked = state.alwaysShowDetails,
            onChange = { onEvent(ProfileEvent.SetDetails(it)) },
            tag = ProfileTags.DETAILS_SWITCH,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val colors = VytaTheme.colors
    // At large fonts three labels cannot share a row: a vertical radio list reads and taps better than wrapping.
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    Column(
        modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Text(
            text = stringResource(R.string.profile_theme_title),
            style = MaterialTheme.typography.titleSmall,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        val container =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(SegmentPadding)
                .selectableGroup()
        if (stacked) {
            Column(modifier = container, verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                ThemeMode.entries.forEach { ThemeOption(it, it == selected, { onSelect(it) }, Modifier.fillMaxWidth()) }
            }
        } else {
            FlowRow(
                modifier = container,
                horizontalArrangement = Arrangement.spacedBy(SegmentGap),
                verticalArrangement = Arrangement.spacedBy(SegmentGap),
            ) {
                ThemeMode.entries.forEach { ThemeOption(it, it == selected, { onSelect(it) }, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ThemeOption(
    mode: ThemeMode,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    Text(
        text = stringResource(mode.label()),
        style = MaterialTheme.typography.labelMedium,
        color = if (isSelected) colors.onAccent else colors.ink,
        textAlign = TextAlign.Center,
        modifier =
            modifier
                .heightIn(min = SegmentMinHeight)
                .clip(VytaShapes.Chip)
                .background(if (isSelected) colors.accent else Color.Transparent)
                .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = VytaSpacing.M, vertical = VytaSpacing.M)
                .testTag(ProfileTags.theme(mode)),
    )
}

private fun ThemeMode.label(): Int =
    when (this) {
        ThemeMode.SYSTEM -> R.string.profile_theme_system
        ThemeMode.LIGHT -> R.string.profile_theme_light
        ThemeMode.DARK -> R.string.profile_theme_dark
    }

@Composable
private fun SwitchRow(
    title: String,
    hint: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    tag: String,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .padding(start = VytaSpacing.L, end = VytaSpacing.M, top = VytaSpacing.S, bottom = VytaSpacing.S)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            Text(text = hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
        // The row carries the toggle semantics; the switch itself is only the picture.
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.clearAndSetSemantics {},
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = colors.accent,
                    checkedThumbColor = colors.onAccent,
                    checkedBorderColor = colors.accent,
                    uncheckedTrackColor = Color.Transparent,
                    uncheckedThumbColor = colors.line,
                    uncheckedBorderColor = colors.line,
                ),
        )
    }
}

// --- Account ------------------------------------------------------------------------------------------------------

@Composable
internal fun AccountCard(
    account: AccountInfo?,
    enabled: Boolean,
    onEvent: (ProfileEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    ProfileCard {
        NavRow(
            icon = R.drawable.ic_ph_key,
            title = stringResource(R.string.profile_change_password),
            hint = account?.let { stringResource(R.string.profile_change_password_hint, MaskedEmail.of(it.email)) },
            onClick = { onEvent(ProfileEvent.ChangePassword) },
            tag = ProfileTags.CHANGE_PASSWORD,
            enabled = enabled,
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = VytaSpacing.L), color = colors.emptyLine)
        NavRow(
            icon = R.drawable.ic_ph_sign_out,
            title = stringResource(R.string.profile_sign_out),
            hint = null,
            onClick = { onEvent(ProfileEvent.SignOutClicked) },
            tag = ProfileTags.SIGN_OUT,
            enabled = enabled,
            showChevron = false,
        )
    }
    if (account?.isAdmin == true) {
        ProfileCard(modifier = Modifier.padding(top = VytaSpacing.M)) {
            NavRow(
                icon = R.drawable.ic_ph_shield_check,
                title = stringResource(R.string.profile_admin),
                hint = stringResource(R.string.profile_admin_hint),
                onClick = { onEvent(ProfileEvent.OpenAdmin) },
                tag = ProfileTags.ADMIN,
                iconTint = colors.accentText,
            )
        }
    }
}

@Composable
private fun NavRow(
    @DrawableRes icon: Int,
    title: String,
    hint: String?,
    onClick: () -> Unit,
    tag: String,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    iconTint: Color = VytaTheme.colors.ink,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.L),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(RowIconSize),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            if (hint != null) Text(text = hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
        if (showChevron) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(ChevronSize),
            )
        }
    }
}

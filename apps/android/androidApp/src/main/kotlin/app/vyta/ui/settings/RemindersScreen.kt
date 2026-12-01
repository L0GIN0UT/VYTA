@file:Suppress("TooManyFunctions", "MatchingDeclarationName") // small composables of one list screen

package app.vyta.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vyta.R
import app.vyta.reminders.canPostNotifications
import app.vyta.shared.presentation.profile.ReminderRow
import app.vyta.shared.presentation.profile.RemindersEvent
import app.vyta.shared.presentation.profile.RemindersUiState
import app.vyta.shared.presentation.profile.RemindersViewModel
import app.vyta.shared.reminders.ReminderId
import app.vyta.ui.components.VytaBanner
import app.vyta.ui.components.VytaBannerAction
import app.vyta.ui.components.VytaBannerTone
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.preview.VytaTallPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import org.koin.compose.viewmodel.koinViewModel

object RemindersTags {
    const val SCREEN = "reminders_screen"
    const val DENIED = "reminders_denied"
    const val OPEN_SETTINGS = "reminders_open_settings"
    const val PHOTO_SOON = "reminders_photo_soon"

    fun switch(id: ReminderId) = "reminders_switch_${id.key}"

    fun time(id: ReminderId) = "reminders_time_${id.key}"
}

private val RowMin = 64.dp
private val TimeIconSize = 18.dp
private const val MINUTES_PER_HOUR = 60
private const val ALPHA_OFF = 0.45f

@Composable
fun RemindersRoot(onBack: () -> Unit, onPhotoSoon: () -> Unit) {
    val viewModel = koinViewModel<RemindersViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val onEvent = rememberUpdatedState(viewModel::onEvent)
    // Android 13+ asks the first time a reminder is switched on; before that the answer is "allowed".
    // The switch the user tapped is kept across the system dialog and applied on "Allow": otherwise the first tap
    // would only ask and the user would have to tap again.
    var pendingSwitch by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onEvent.value(RemindersEvent.NotificationsPermission(granted))
            val key = pendingSwitch
            pendingSwitch = null
            val id = key?.let(ReminderId::parse)
            if (granted && id != null) onEvent.value(RemindersEvent.SetEnabled(id, true))
        }
    // The user may switch notifications on in the phone settings and come back: the banner follows.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val allowed = canPostNotifications(context) || !askedBefore(context)
                    onEvent.value(RemindersEvent.NotificationsPermission(allowed))
                }
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    RemindersScreen(
        state = state,
        onEvent = { event ->
            val switchOn = event is RemindersEvent.SetEnabled && event.enabled
            if (switchOn && !canPostNotifications(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                markAsked(context)
                pendingSwitch = (event as RemindersEvent.SetEnabled).id.key
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.onEvent(event)
            }
        },
        onBack = onBack,
        onPhotoSoon = onPhotoSoon,
        onOpenSettings = {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        },
    )
}

private const val PREFS = "reminder_permission"
private const val ASKED = "asked"

private fun askedBefore(context: android.content.Context) =
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(ASKED, false)

private fun markAsked(context: android.content.Context) {
    context
        .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putBoolean(ASKED, true)
        .apply()
}

@Composable
fun RemindersScreen(
    state: RemindersUiState,
    onEvent: (RemindersEvent) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onPhotoSoon: () -> Unit = {},
) {
    SettingsFrame(
        title = stringResource(R.string.reminders_title),
        onBack = onBack,
        modifier = modifier,
        tag = RemindersTags.SCREEN,
    ) {
        if (!state.notificationsAllowed) {
            VytaBanner(
                title = stringResource(R.string.reminders_denied_title),
                text = stringResource(R.string.reminders_denied_body),
                icon = R.drawable.ic_ph_warning_circle,
                action = VytaBannerAction(stringResource(R.string.reminders_open_settings), onOpenSettings),
                tone = VytaBannerTone.Calm,
                modifier = Modifier.fillMaxWidth().testTag(RemindersTags.DENIED),
            )
        }
        GroupLabel(stringResource(R.string.reminders_section_meals))
        SurfaceCard {
            state.meals.forEachIndexed { index, row ->
                if (index > 0) Divider()
                ReminderLine(row, row.name.orEmpty(), state.notificationsAllowed, onEvent)
            }
        }
        Caption(stringResource(R.string.reminders_meals_note), modifier = Modifier.padding(horizontal = VytaSpacing.L))
        GroupLabel(stringResource(R.string.reminders_section_weigh))
        SurfaceCard {
            ReminderLine(
                state.weighIn,
                stringResource(R.string.reminders_weigh_title),
                state.notificationsAllowed,
                onEvent,
            )
        }
        Caption(stringResource(R.string.reminders_weigh_note), modifier = Modifier.padding(horizontal = VytaSpacing.L))
        GroupLabel(stringResource(R.string.reminders_section_other))
        SurfaceCard {
            NavRow(
                title = stringResource(R.string.reminders_photo_title),
                hint = stringResource(R.string.reminders_photo_hint),
                soon = true,
                onClick = onPhotoSoon,
                modifier = Modifier.testTag(RemindersTags.PHOTO_SOON),
            )
        }
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(modifier = Modifier.padding(horizontal = VytaSpacing.L), color = VytaTheme.colors.emptyLine)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderLine(
    row: ReminderRow,
    name: String,
    allowed: Boolean,
    onEvent: (RemindersEvent) -> Unit,
) {
    val colors = VytaTheme.colors
    val timeText = timeText(row.minuteOfDay)
    // At large fonts the name, the time and the switch cannot share a line: they wrap under each other.
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RowMin)
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f, fill = true)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = if (row.enabled) colors.ink else colors.sec,
            )
            Text(
                text = stringResource(R.string.reminders_every_day),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
        val describe = stringResource(R.string.reminders_time_description, name, timeText)
        var picking by rememberSaveable { mutableStateOf(false) }
        // A bordered chip with a clock: it reads as something to tap, not as a plain label.
        Row(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Chip)
                    .clickable(role = Role.Button) { picking = true }
                    .wrapContentHeight(Alignment.CenterVertically)
                    .border(1.dp, colors.line, VytaShapes.Chip)
                    .background(colors.surf2, VytaShapes.Chip)
                    .padding(horizontal = VytaSpacing.M, vertical = VytaSpacing.S)
                    .semantics(mergeDescendants = true) { contentDescription = describe }
                    .testTag(RemindersTags.time(row.id)),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_clock),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(TimeIconSize),
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.titleMedium,
                color = if (row.enabled) colors.ink else colors.sec,
            )
        }
        if (picking) {
            ReminderTimeSheet(
                title = name,
                initialMinuteOfDay = row.minuteOfDay,
                onSave = {
                    picking = false
                    onEvent(RemindersEvent.SetTime(row.id, it))
                },
                onDismiss = { picking = false },
            )
        }
        Row(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    // The press ripple follows the switch's own pill shape, not a square around it.
                    .clip(CircleShape)
                    .toggleable(
                        value = row.enabled && allowed,
                        enabled = allowed,
                        role = Role.Switch,
                        onValueChange = { onEvent(RemindersEvent.SetEnabled(row.id, it)) },
                    ).semantics { contentDescription = name }
                    .testTag(RemindersTags.switch(row.id)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Switch(
                checked = row.enabled && allowed,
                onCheckedChange = null,
                enabled = allowed,
                modifier = Modifier.clearAndSetSemantics {},
                colors =
                    SwitchDefaults.colors(
                        checkedTrackColor = colors.accent,
                        checkedThumbColor = colors.onAccent,
                        checkedBorderColor = colors.accent,
                        uncheckedTrackColor = Color.Transparent,
                        uncheckedThumbColor = colors.line,
                        uncheckedBorderColor = colors.line,
                        disabledUncheckedTrackColor = Color.Transparent,
                        disabledUncheckedThumbColor = colors.line.copy(alpha = ALPHA_OFF),
                        disabledUncheckedBorderColor = colors.line.copy(alpha = ALPHA_OFF),
                    ),
            )
        }
    }
}

/** "9:00", "13:30": no leading zero on the hour, like the rest of the app. */
internal fun timeText(minuteOfDay: Int): String =
    "${minuteOfDay / MINUTES_PER_HOUR}:${(minuteOfDay % MINUTES_PER_HOUR).toString().padStart(2, '0')}"

@Suppress("MagicNumber") // sample data of the previews
private val previewState =
    RemindersUiState(
        meals =
            listOf(
                ReminderRow(ReminderId.Meal("breakfast"), "Завтрак", true, 9 * 60),
                ReminderRow(ReminderId.Meal("lunch"), "Обед", true, 13 * 60 + 30),
                ReminderRow(ReminderId.Meal("snack"), "Перекус", false, 16 * 60),
            ),
        weighIn = ReminderRow(ReminderId.WeighIn, null, true, 7 * 60 + 30),
    )

@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun RemindersPreview() {
    VytaTheme { RemindersScreen(previewState, {}, {}, {}) }
}

@VytaPreviews
@VytaPhonePreviews
@VytaTallPreviews
@Composable
private fun RemindersDeniedPreview() {
    VytaTheme { RemindersScreen(previewState.copy(notificationsAllowed = false), {}, {}, {}) }
}

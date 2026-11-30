package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.reminders.ReminderId
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One switch of the reminders screen; [name] is the live meal name, null for the weigh-in. */
data class ReminderRow(
    val id: ReminderId,
    val name: String?,
    val enabled: Boolean,
    val minuteOfDay: Int,
)

data class RemindersUiState(
    val meals: List<ReminderRow> = emptyList(),
    val weighIn: ReminderRow =
        ReminderRow(ReminderId.WeighIn, null, enabled = false, minuteOfDay = ReminderSettings.DEFAULT_WEIGH_IN),
    /** False once the user refused notifications in the system: the switches are inert and a banner explains. */
    val notificationsAllowed: Boolean = true,
)

sealed interface RemindersEvent {
    data class SetEnabled(
        val id: ReminderId,
        val enabled: Boolean,
    ) : RemindersEvent

    data class SetTime(
        val id: ReminderId,
        val minuteOfDay: Int,
    ) : RemindersEvent

    /** The system permission answer (also sent when the screen comes back from the phone settings). */
    data class NotificationsPermission(
        val allowed: Boolean,
    ) : RemindersEvent
}

/**
 * Local reminders: one per visible meal plus the weigh-in, all off until the user asks (no push service, nothing
 * leaves the phone). Every change is stored and the platform scheduler is told the whole new list, so the alarms
 * always equal the settings.
 */
class RemindersViewModel(
    private val settings: SettingsStore,
    private val slots: MealSlotRepository,
) : ViewModel() {
    private val allowed = MutableStateFlow(true)

    // Read-modify-write of the whole settings object: two quick taps must not overwrite each other.
    private val writeLock = Mutex()

    val state: StateFlow<RemindersUiState> =
        combine(settings.settings, slots.observeSlots(), allowed) { prefs, all, allowed ->
            val reminders = prefs.reminders
            RemindersUiState(
                meals =
                    all.filter { !it.hidden }.map { slot ->
                        val config = reminders.meal(slot.key)
                        ReminderRow(
                            ReminderId.Meal(slot.key),
                            slot.name,
                            config.enabled,
                            config.minuteOfDay ?: slot.defaultMinute,
                        )
                    },
                weighIn =
                    ReminderRow(
                        ReminderId.WeighIn,
                        null,
                        reminders.weighIn.enabled,
                        reminders.weighIn.minuteOfDay ?: ReminderSettings.DEFAULT_WEIGH_IN,
                    ),
                notificationsAllowed = allowed,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RemindersUiState())

    fun onEvent(event: RemindersEvent) {
        when (event) {
            is RemindersEvent.SetEnabled -> if (allowed.value) change(event.id) { it.copy(enabled = event.enabled) }
            is RemindersEvent.SetTime -> change(event.id) { it.copy(minuteOfDay = event.minuteOfDay) }
            is RemindersEvent.NotificationsPermission -> allowed.update { event.allowed }
        }
    }

    private fun change(id: ReminderId, edit: (ReminderConfig) -> ReminderConfig) {
        viewModelScope.launch {
            writeLock.withLock {
                val current = settings.settings.first().reminders
                val updated =
                    when (id) {
                        ReminderId.WeighIn -> current.copy(weighIn = edit(current.weighIn))
                        is ReminderId.Meal -> current.withMeal(id.slotKey, edit(current.meal(id.slotKey)))
                    }
                settings.setReminders(updated)
            }
        }
    }
}

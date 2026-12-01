package app.vyta.shared.reminders

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.today
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.EntryStatus
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/** What a reminder is about. [key] is stable text used as the unique name of the scheduled work. */
sealed interface ReminderId {
    val key: String

    data class Meal(
        val slotKey: String,
    ) : ReminderId {
        override val key: String get() = "$MEAL_PREFIX$slotKey"
    }

    data object WeighIn : ReminderId {
        override val key: String get() = WEIGH_KEY
    }

    companion object {
        private const val MEAL_PREFIX = "meal:"
        private const val WEIGH_KEY = "weigh"

        fun parse(key: String): ReminderId? =
            when {
                key == WEIGH_KEY -> WeighIn
                key.startsWith(MEAL_PREFIX) && key.length > MEAL_PREFIX.length -> Meal(key.removePrefix(MEAL_PREFIX))
                else -> null
            }
    }
}

/** One reminder that should exist: when it fires (minutes since midnight) and what it is about. */
data class ScheduledReminder(
    val id: ReminderId,
    val minuteOfDay: Int,
)

/**
 * The reminders that should be scheduled for these settings: only meals that exist and are visible, and only those
 * switched on. A hidden meal never reminds (its entries stay, but the diary does not offer it).
 */
fun ReminderSettings.scheduled(slots: List<MealSlot>): List<ScheduledReminder> =
    buildList {
        slots.filter { !it.hidden }.forEach { slot ->
            val config = meal(slot.key)
            if (config.enabled) {
                add(ScheduledReminder(ReminderId.Meal(slot.key), config.minuteOfDay ?: slot.defaultMinute))
            }
        }
        if (weighIn.enabled) {
            add(ScheduledReminder(ReminderId.WeighIn, weighIn.minuteOfDay ?: ReminderSettings.DEFAULT_WEIGH_IN))
        }
    }

/** Keeps the platform's alarms equal to [reminders]: everything not listed is cancelled. */
interface ReminderScheduler {
    fun reschedule(reminders: List<ScheduledReminder>)
}

object NoReminderScheduler : ReminderScheduler {
    override fun reschedule(reminders: List<ScheduledReminder>) = Unit
}

/** Whether the user already weighed in on a day. */
fun interface WeighInLog {
    suspend fun hasWeighIn(date: LocalDate): Boolean
}

/** Weight tracking is a later slice (4.6): until it exists nobody has weighed in, so the reminder always fires. */
object NoWeighInLog : WeighInLog {
    override suspend fun hasWeighIn(date: LocalDate): Boolean = false
}

sealed interface ReminderDecision {
    /** [mealName] is the current name of the meal (null for the weigh-in). */
    data class Remind(
        val id: ReminderId,
        val mealName: String?,
    ) : ReminderDecision

    data class Skip(
        val reason: SkipReason,
    ) : ReminderDecision
}

enum class SkipReason { DISABLED, MEAL_HIDDEN, MEAL_MISSING, ALREADY_LOGGED }

/**
 * Decided at fire time, from the current data, so a stale schedule can never nag: "Если приём уже записан,
 * напоминания не будет", and the same for the weigh-in.
 */
class DecideReminder(
    private val settings: SettingsStore,
    private val slots: MealSlotRepository,
    private val diary: DiaryRepository,
    private val weighIns: WeighInLog,
    private val clock: AppClock,
) {
    suspend operator fun invoke(id: ReminderId): ReminderDecision {
        val reminders = settings.settings.first().reminders
        val today = clock.today()
        return when (id) {
            ReminderId.WeighIn -> weighIn(reminders, today)
            is ReminderId.Meal -> meal(reminders.meal(id.slotKey), id, today)
        }
    }

    private suspend fun weighIn(reminders: ReminderSettings, today: LocalDate): ReminderDecision =
        when {
            !reminders.weighIn.enabled -> ReminderDecision.Skip(SkipReason.DISABLED)
            weighIns.hasWeighIn(today) -> ReminderDecision.Skip(SkipReason.ALREADY_LOGGED)
            else -> ReminderDecision.Remind(ReminderId.WeighIn, null)
        }

    private suspend fun meal(
        config: ReminderConfig,
        id: ReminderId.Meal,
        today: LocalDate,
    ): ReminderDecision {
        val slot = slots.get(id.slotKey)
        return when {
            !config.enabled -> {
                ReminderDecision.Skip(SkipReason.DISABLED)
            }

            slot == null -> {
                ReminderDecision.Skip(SkipReason.MEAL_MISSING)
            }

            slot.hidden -> {
                ReminderDecision.Skip(SkipReason.MEAL_HIDDEN)
            }

            diary.entries(today, id.slotKey).any { it.status == EntryStatus.CONFIRMED } -> {
                ReminderDecision.Skip(SkipReason.ALREADY_LOGGED)
            }

            else -> {
                ReminderDecision.Remind(id, slot.name)
            }
        }
    }
}

/**
 * The one place that keeps the platform jobs equal to the data: it watches the reminder settings AND the meal slots
 * (a hidden, renamed-away or deleted meal drops its reminder) and tells the scheduler whenever the resulting list
 * changes, including once at start (after an app update or a process start). Never returns; run it in a scope.
 */
class KeepRemindersInSync(
    private val settings: SettingsStore,
    private val slots: MealSlotRepository,
    private val scheduler: ReminderScheduler,
) {
    suspend operator fun invoke() {
        combine(settings.settings.map { it.reminders }, slots.observeSlots()) { reminders, all ->
            reminders.scheduled(all)
        }.distinctUntilChanged().collect { scheduler.reschedule(it) }
    }

    /** Whether [id] is still switched on at [minuteOfDay]: a job that finds it is not must not chain a new one. */
    suspend fun isStillScheduled(id: ReminderId, minuteOfDay: Int): Boolean =
        settings.settings
            .first()
            .reminders
            .scheduled(slots.observeSlots().first())
            .any { it.id == id && it.minuteOfDay == minuteOfDay }
}

package app.vyta.shared.settings

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One local reminder: on or off and, when the user changed it, its own time (minutes since midnight). */
data class ReminderConfig(
    val enabled: Boolean = false,
    /** Null: the default time of the reminder (the meal slot's usual time, or [ReminderSettings.DEFAULT_WEIGH_IN]). */
    val minuteOfDay: Int? = null,
)

/**
 * Device-local reminders (nothing leaves the phone, no push service): one per meal slot, keyed by the slot key, and
 * one for weighing in. Reminders are opt-in, so every default is off.
 */
data class ReminderSettings(
    val meals: Map<String, ReminderConfig> = emptyMap(),
    val weighIn: ReminderConfig = ReminderConfig(),
) {
    fun meal(slotKey: String): ReminderConfig = meals[slotKey] ?: ReminderConfig()

    fun withMeal(slotKey: String, config: ReminderConfig) = copy(meals = meals + (slotKey to config))

    /** Whether any reminder is on: the permission is only needed (and asked for) then. */
    val anyEnabled: Boolean get() = weighIn.enabled || meals.values.any { it.enabled }

    /** `meal:<key>=<0|1>@<minute|->;...;weigh=<0|1>@<minute|->`; keys never contain `;`, `=` or `@`. */
    fun encode(): String =
        buildList {
            meals.forEach { (key, config) -> add("$MEAL_PREFIX$key=${config.encode()}") }
            add("$WEIGH_KEY=${weighIn.encode()}")
        }.joinToString(SEPARATOR)

    companion object {
        const val DEFAULT_WEIGH_IN = 7 * 60 + 30
        private const val MEAL_PREFIX = "meal:"
        private const val WEIGH_KEY = "weigh"
        private const val SEPARATOR = ";"
        private const val MINUTES_PER_DAY = 1440

        /** Unreadable parts are dropped instead of failing: a damaged preference must not break the settings. */
        fun decode(text: String?): ReminderSettings {
            if (text.isNullOrBlank()) return ReminderSettings()
            var meals = emptyMap<String, ReminderConfig>()
            var weigh = ReminderConfig()
            text.split(SEPARATOR).forEach { part ->
                val name = part.substringBefore('=', "")
                val config = decodeConfig(part.substringAfter('=', ""))
                when {
                    config == null -> {
                        Unit
                    }

                    name == WEIGH_KEY -> {
                        weigh = config
                    }

                    name.startsWith(MEAL_PREFIX) && name.length > MEAL_PREFIX.length -> {
                        meals = meals + (name.removePrefix(MEAL_PREFIX) to config)
                    }
                }
            }
            return ReminderSettings(meals, weigh)
        }

        private fun decodeConfig(text: String): ReminderConfig? {
            val enabled = text.substringBefore('@', "")
            val minute = text.substringAfter('@', "")
            val parsed = if (minute == NO_MINUTE) null else minute.toIntOrNull()
            val valid = (enabled == "0" || enabled == "1") && (minute == NO_MINUTE || parsed in 0 until MINUTES_PER_DAY)
            return if (valid) ReminderConfig(enabled == "1", parsed) else null
        }

        private const val NO_MINUTE = "-"
    }
}

private fun ReminderConfig.encode() = "${if (enabled) 1 else 0}@${minuteOfDay ?: "-"}"

/** When a daily reminder fires next. */
object ReminderClock {
    private const val MINUTES_PER_HOUR = 60

    /**
     * The next time of day [minuteOfDay] strictly after [nowMillis] in [zone]. A time that already passed today
     * means tomorrow. Computed in local calendar days, so a daylight-saving change does not shift the clock time.
     */
    fun nextFireMillis(
        nowMillis: Long,
        minuteOfDay: Int,
        zone: TimeZone,
    ): Long {
        val today: LocalDate = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        val todayFire = fireOn(today, minuteOfDay, zone)
        return if (todayFire > nowMillis) todayFire else fireOn(today.plus(1, DateTimeUnit.DAY), minuteOfDay, zone)
    }

    private fun fireOn(
        date: LocalDate,
        minuteOfDay: Int,
        zone: TimeZone,
    ): Long =
        LocalDateTime(date, LocalTime(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR))
            .toInstant(zone)
            .toEpochMilliseconds()
}

package app.vyta.shared.common

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val MINUTES_PER_HOUR = 60

/** Injectable time source so tests (and the sync engine) never depend on the wall clock. */
interface AppClock {
    fun nowMillis(): Long

    fun timeZone(): TimeZone
}

fun AppClock.today(): LocalDate = localDateTime().date

/** Minutes since local midnight, 0..1439. */
fun AppClock.minuteOfDay(): Int {
    val time = localDateTime().time
    return time.hour * MINUTES_PER_HOUR + time.minute
}

private fun AppClock.localDateTime() = Instant.fromEpochMilliseconds(nowMillis()).toLocalDateTime(timeZone())

object SystemAppClock : AppClock {
    override fun nowMillis(): Long =
        kotlin.time.Clock.System
            .now()
            .toEpochMilliseconds()

    override fun timeZone(): TimeZone = TimeZone.currentSystemDefault()
}

/**
 * `updated_at` for a mutation of an existing row: never goes backwards or stays equal, even if the device
 * clock is behind the previous write. Last-write-wins on the server relies on strictly increasing values.
 */
fun nextUpdatedAt(now: Long, previous: Long?): Long = if (previous == null) now else maxOf(now, previous + 1)

package app.vyta.shared.goals

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.today
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus

/** Emits today's date now and again every time it changes (midnight, a time-zone or clock change at the next check). */
fun todayFlow(clock: AppClock): Flow<LocalDate> =
    flow {
        while (true) {
            val today = clock.today()
            emit(today)
            delay(millisUntilNextDay(clock, today))
        }
    }.distinctUntilChanged()

private const val MIN_WAIT_MILLIS = 1_000L

/** From the emitted [today], not a fresh read of the clock: the two reads could straddle midnight. */
private fun millisUntilNextDay(clock: AppClock, today: LocalDate): Long {
    val nextMidnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(clock.timeZone())
    return (nextMidnight.toEpochMilliseconds() - clock.nowMillis()).coerceAtLeast(MIN_WAIT_MILLIS)
}

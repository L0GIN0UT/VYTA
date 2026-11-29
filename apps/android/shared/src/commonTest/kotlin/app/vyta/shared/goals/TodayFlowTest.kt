@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.goals

import app.cash.turbine.test
import app.vyta.shared.common.MutableClock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class TodayFlowTest {
    private val millisPerHour = 3_600_000L

    @Test
    fun emitsTodayAndThenTheNextDayAtMidnight() =
        runTest {
            val clock = MutableClock() // 2026-03-10 12:00 UTC
            todayFlow(clock).test {
                assertEquals(LocalDate(2026, 3, 10), awaitItem())

                // Twelve hours to midnight: nothing before it, the new day right after it.
                clock.millis += 12 * millisPerHour
                advanceTimeBy(12 * millisPerHour - 1)
                expectNoEvents()
                advanceTimeBy(2)
                assertEquals(LocalDate(2026, 3, 11), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aDeviceClockThatJumpsBackIsFollowedAtTheNextCheck() =
        runTest {
            val clock = MutableClock()
            todayFlow(clock).test {
                assertEquals(LocalDate(2026, 3, 10), awaitItem())
                clock.millis -= 48 * millisPerHour
                advanceTimeBy(12 * millisPerHour + 1)
                assertEquals(LocalDate(2026, 3, 8), awaitItem())
                assertEquals(true, currentTime > 0)
                cancelAndIgnoreRemainingEvents()
            }
        }
}

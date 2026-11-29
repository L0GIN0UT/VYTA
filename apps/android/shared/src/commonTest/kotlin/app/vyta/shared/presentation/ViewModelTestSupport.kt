@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation

import app.vyta.shared.common.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

/**
 * Runs [body] with `Dispatchers.Main` on the SAME scheduler as the test, so ViewModel coroutines run eagerly and
 * `advanceTimeBy` moves their delays (countdown timers).
 */
fun runVmTest(body: suspend TestScope.() -> Unit) =
    runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            body()
        } finally {
            // Countdown timers still pending in virtual time must finish while Main still exists.
            testScheduler.advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

/** A clock a test moves by hand; the zone is UTC so local dates are predictable. */
class ManualClock(
    var millis: Long = START_MILLIS,
) : AppClock {
    override fun nowMillis(): Long = millis

    override fun timeZone(): TimeZone = TimeZone.UTC

    companion object {
        /** 2026-11-29 12:00 UTC. */
        const val START_MILLIS = 1_795_953_600_000L
    }
}

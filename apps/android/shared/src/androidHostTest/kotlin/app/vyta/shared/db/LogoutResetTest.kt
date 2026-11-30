package app.vyta.shared.db

import app.vyta.shared.account.DeviceStateReset
import app.vyta.shared.account.ExportFiles
import app.vyta.shared.diary.DbTest
import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.reminders.ScheduledReminder
import app.vyta.shared.settings.AppSettings
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.WaterGoal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Per-user device state that is not in the database (reminder alarms, the water goal, exported files) is reset with
 * the wipe, and a reset that fails is repeated by the pending-wipe retry.
 */
class LogoutResetTest : DbTest() {
    private var resets = 0
    private var failNext = false

    private fun guard() =
        SqlDelightLocalDataGuard(env.database, kotlinx.coroutines.Dispatchers.Unconfined, env.driver) {
            if (failNext) {
                failNext = false
                error("reset failed")
            }
            resets++
        }

    @Test
    fun signOutRunsTheResetOnce() =
        runTest {
            val guard = guard()
            guard.onLogin("user-a")

            guard.onLogout()

            assertEquals(1, resets)
        }

    @Test
    fun aFailedResetKeepsThePendingMarkerSoTheNextStartRepeatsIt() =
        runTest {
            val guard = guard()
            guard.onLogin("user-a")
            failNext = true

            assertFailsWith<IllegalStateException> { guard.onLogout() }
            assertEquals(0, resets)

            guard.finishPendingWipe()

            assertEquals(1, resets)
            guard.finishPendingWipe()
            assertEquals(1, resets, "nothing pending any more")
        }

    @Test
    fun anotherUserLoggingInAlsoResetsTheDeviceState() =
        runTest {
            val guard = guard()
            guard.onLogin("user-a")

            guard.onLogin("user-b")

            assertEquals(1, resets)
        }

    @Test
    fun deviceStateResetCancelsAlarmsAndRestoresDefaultsAndClearsExports() =
        runTest {
            val settings =
                InMemorySettingsStore(
                    AppSettings(
                        waterGoalMl = 3000,
                        reminders =
                            ReminderSettings().copy(
                                weighIn = ReminderConfig(enabled = true, minuteOfDay = 420),
                            ),
                    ),
                )
            val scheduled = mutableListOf<List<ScheduledReminder>>()
            val scheduler =
                object : ReminderScheduler {
                    override fun reschedule(reminders: List<ScheduledReminder>) {
                        scheduled += reminders
                    }
                }
            var cleared = 0
            val exports =
                object : ExportFiles {
                    override fun clearAll() {
                        cleared++
                    }

                    override fun clearOlderThan(maxAgeMillis: Long) = Unit
                }

            DeviceStateReset(settings, scheduler, exports)()

            assertEquals(listOf(emptyList<ScheduledReminder>()), scheduled, "every job is cancelled")
            assertEquals(1, cleared)
            val after = settings.settings.first()
            assertEquals(WaterGoal.DEFAULT_ML, after.waterGoalMl)
            assertEquals(false, after.reminders.anyEnabled)
        }

    @Test
    fun theSameUserLoggingBackInKeepsTheDeviceState() =
        runTest {
            val guard = guard()
            guard.onLogin("user-a")

            guard.onLogin("user-a")

            assertEquals(0, resets)
            assertNull(null)
        }
}

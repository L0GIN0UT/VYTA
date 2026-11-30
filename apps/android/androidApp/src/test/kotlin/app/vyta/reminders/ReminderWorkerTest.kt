package app.vyta.reminders

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.vyta.shared.reminders.NoReminderScheduler
import app.vyta.shared.reminders.ReminderId
import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.reminders.WeighInLog
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.SettingsStore
import app.vyta.testing.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val WORK_TAG = "vyta-reminder"
private const val MINUTE = 7 * 60 + 30

/**
 * The daily chain of a reminder: whatever happens to today's job (skipped, failed), tomorrow's is queued as long as the
 * reminder is still on; a switched-off reminder ends its chain.
 */
@RunWith(RobolectricTestRunner::class)
class ReminderWorkerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        loadKoinModules(module { single<ReminderScheduler> { NoReminderScheduler } })
    }

    private fun weighInSwitched(on: Boolean) =
        runBlocking {
            TestApp
                .get<SettingsStore>()
                .setReminders(ReminderSettings(weighIn = ReminderConfig(enabled = on, minuteOfDay = MINUTE)))
        }

    private fun weighInLog(log: WeighInLog) = loadKoinModules(module { single<WeighInLog> { log } })

    private fun worker() =
        TestListenableWorkerBuilder<ReminderWorker>(context)
            .setInputData(workDataOf("id" to ReminderId.WeighIn.key, "minute" to MINUTE))
            .build()

    private fun queued(): List<WorkInfo> =
        WorkManager
            .getInstance(context)
            .getWorkInfosByTag(WORK_TAG)
            .get()
            .filter { it.state == WorkInfo.State.ENQUEUED }

    @Test
    fun aSkippedReminderStillQueuesTomorrowsJob() {
        weighInSwitched(on = true)
        weighInLog { true } // already weighed today: the decision is "skip"

        val result = runBlocking { worker().doWork() }

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(1, queued().size, "tomorrow's job is chained after a skip")
    }

    @Test
    fun aFailingDecisionStillQueuesTomorrowsJobAndTheErrorIsNotSwallowed() {
        weighInSwitched(on = true)
        weighInLog { error("the diary could not be read") }

        assertFailsWith<IllegalStateException> { runBlocking { worker().doWork() } }

        assertEquals(1, queued().size, "one bad day must not silence the reminder for good")
    }

    @Test
    fun aReminderSwitchedOffEndsItsChain() {
        weighInSwitched(on = false)

        val result = runBlocking { worker().doWork() }

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(queued().isEmpty(), "an off reminder queues nothing")
    }
}

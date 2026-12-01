package app.vyta.account

import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.reminders.NoReminderScheduler
import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.WaterGoal
import app.vyta.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a sign-out leaves on the phone besides the database: exported files and the per-user settings. */
@RunWith(RobolectricTestRunner::class)
class LogoutCleanupTest {
    private val exports get() = TestApp.get<CacheExportFiles>()

    // WorkManager is not started in unit tests; the reminder jobs are checked by their own tests.
    @Before
    fun noPlatformJobs() {
        loadKoinModules(module { single<ReminderScheduler> { NoReminderScheduler } })
    }

    private fun leaveAnExport(name: String, ageMillis: Long = 0L): File {
        exports.directory.mkdirs()
        return File(exports.directory, name).apply {
            writeText("""{"profile":{}}""")
            setLastModified(System.currentTimeMillis() - ageMillis)
        }
    }

    @Test
    fun signingOutEmptiesTheExportFolderAndResetsTheWaterGoal() {
        val file = leaveAnExport("vyta-export.json")
        runBlocking { TestApp.get<SettingsStore>().setWaterGoalMl(3000) }

        runBlocking { TestApp.get<LocalDataGuard>().onLogout() }

        assertFalse(file.exists(), "the exported file is gone")
        assertTrue(
            exports.directory
                .listFiles()
                .orEmpty()
                .isEmpty(),
        )
        assertEquals(
            WaterGoal.DEFAULT_ML,
            runBlocking {
                TestApp
                    .get<SettingsStore>()
                    .settings
                    .first()
                    .waterGoalMl
            },
        )
    }

    @Test
    fun theStartupSweepRemovesOnlyStaleExports() {
        val stale = leaveAnExport("old.json", ageMillis = TWO_HOURS)
        val fresh = leaveAnExport("new.json")

        exports.clearOlderThan(ONE_HOUR)

        assertFalse(stale.exists())
        assertTrue(fresh.exists())
    }

    private companion object {
        const val ONE_HOUR = 60 * 60 * 1000L
        const val TWO_HOURS = 2 * ONE_HOUR
    }
}

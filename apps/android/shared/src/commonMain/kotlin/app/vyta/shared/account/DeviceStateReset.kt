package app.vyta.shared.account

import app.vyta.shared.reminders.ReminderScheduler
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.WaterGoal

/**
 * Files the data export leaves on the phone while the share sheet reads them. They hold the account's data, so they
 * are removed before the next export, on sign-out and account deletion, and when the app starts (stale ones only).
 */
interface ExportFiles {
    /** Removes every exported file. */
    fun clearAll()

    /** Removes exported files older than [maxAgeMillis] (the share sheet is long done with them). */
    fun clearOlderThan(maxAgeMillis: Long)
}

object NoExportFiles : ExportFiles {
    override fun clearAll() = Unit

    override fun clearOlderThan(maxAgeMillis: Long) = Unit
}

/**
 * What a sign-out or account deletion resets besides the database: the per-user settings that live on the device
 * (reminders, water goal), the platform reminder jobs and the exported files. The next account must not inherit
 * them, and a reminder must never fire for a signed-out phone.
 */
class DeviceStateReset(
    private val settings: SettingsStore,
    private val scheduler: ReminderScheduler,
    private val exports: ExportFiles,
) {
    suspend operator fun invoke() {
        scheduler.reschedule(emptyList())
        settings.setReminders(ReminderSettings())
        settings.setWaterGoalMl(WaterGoal.DEFAULT_ML)
        exports.clearAll()
    }
}

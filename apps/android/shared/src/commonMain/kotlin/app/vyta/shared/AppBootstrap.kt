package app.vyta.shared

import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.diary.MealSlotRepository

/**
 * Process-start work, in order: seed the default meal slots, restore the stored session, start the sync
 * lifecycle. Seeding comes first so a user who logs in on a fresh install can log food at once; restore and the
 * lifecycle run even if seeding or restoring fails (the UI then simply sees "signed out").
 */
class AppBootstrap(
    private val auth: AuthRepository,
    private val slots: MealSlotRepository,
    private val startSync: () -> Unit,
) {
    suspend fun run() {
        try {
            try {
                slots.ensureDefaults()
            } finally {
                auth.restore()
            }
        } finally {
            startSync()
        }
    }
}

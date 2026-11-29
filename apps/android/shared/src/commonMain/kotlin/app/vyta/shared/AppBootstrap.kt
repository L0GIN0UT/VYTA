package app.vyta.shared

import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.diary.MealSlotRepository

/**
 * Process-start work, in order: finish an interrupted sign-out wipe, seed the default meal slots, restore the
 * stored session, start the sync lifecycle. Seeding comes first so a user who logs in on a fresh install can log
 * food at once; restore and the lifecycle run even if seeding or restoring fails (the UI then simply sees
 * "signed out").
 */
class AppBootstrap(
    private val auth: AuthRepository,
    private val slots: MealSlotRepository,
    /** Repeats a sign-out wipe that was cut short, before anything reads the database. */
    private val finishPendingWipe: suspend () -> Unit = {},
    private val startSync: () -> Unit,
) {
    suspend fun run() {
        try {
            try {
                try {
                    finishPendingWipe()
                } finally {
                    slots.ensureDefaults()
                }
            } finally {
                auth.restore()
            }
        } finally {
            startSync()
        }
    }
}

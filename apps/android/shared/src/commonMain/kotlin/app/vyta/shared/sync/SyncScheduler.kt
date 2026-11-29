package app.vyta.shared.sync

/** Platform hook that runs the sync engine in the background (WorkManager on Android). */
interface SyncScheduler {
    /** Asks for a sync soon; must never cancel a sync that is already running. */
    fun requestSync()

    /** Like [requestSync] but not before [delaySeconds] (the server asked us to back off). */
    fun requestSyncAfter(delaySeconds: Long)

    /** Idempotent: enqueues the periodic sync once. */
    fun schedulePeriodic()

    /** Cancels periodic and pending one-time syncs (logout). */
    fun cancelAll()
}

/** Log sink of the sync layer; messages must never contain user data (entity name and id only). */
interface SyncLogger {
    fun warn(message: String)
}

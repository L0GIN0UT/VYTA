package app.vyta.shared.sync

/** Names and timings of the background sync work, shared so tests can pin them. */
object SyncWorkSpec {
    /** Unique periodic work, kept (not replaced) when scheduled again. */
    const val PERIODIC_NAME = "vyta-sync-periodic"

    /** Unique one-time work; always appended to the chain, never replacing a running sync. */
    const val NOW_NAME = "vyta-sync-now"

    const val PERIODIC_INTERVAL_HOURS = 1L
    const val BACKOFF_SECONDS = 30L
}

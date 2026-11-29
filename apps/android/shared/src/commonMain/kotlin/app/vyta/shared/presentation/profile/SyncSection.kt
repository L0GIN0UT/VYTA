package app.vyta.shared.presentation.profile

import app.vyta.shared.sync.SyncStatus

private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val HOURS_PER_DAY = 24L

/** How long ago the last good sync was; typed so the UI picks the Russian plural. */
sealed interface LastSyncAge {
    data object Never : LastSyncAge

    data object JustNow : LastSyncAge

    data class Minutes(
        val count: Int,
    ) : LastSyncAge

    data class Hours(
        val count: Int,
    ) : LastSyncAge

    data class Days(
        val count: Int,
    ) : LastSyncAge

    companion object {
        /** A time in the future (clock moved back) counts as just now. */
        fun of(lastSuccessAt: Long?, nowMillis: Long): LastSyncAge {
            if (lastSuccessAt == null) return Never
            val minutes = (nowMillis - lastSuccessAt) / MILLIS_PER_MINUTE
            return when {
                minutes < 1 -> JustNow
                minutes < MINUTES_PER_HOUR -> Minutes(minutes.toInt())
                minutes / MINUTES_PER_HOUR < HOURS_PER_DAY -> Hours((minutes / MINUTES_PER_HOUR).toInt())
                else -> Days((minutes / MINUTES_PER_HOUR / HOURS_PER_DAY).toInt())
            }
        }
    }
}

/**
 * The sync card of the profile. Offline dominates: nothing can be sent, so no action is offered. Ops refused for good
 * ([Failed]) can be put back; ops the server does not understand yet ([Rejected]) wait for a newer app and are only
 * shown, never retried.
 */
sealed interface SyncSectionState {
    val lastSync: LastSyncAge

    data class Synced(
        override val lastSync: LastSyncAge,
    ) : SyncSectionState

    data class Pending(
        val count: Int,
        override val lastSync: LastSyncAge,
    ) : SyncSectionState

    data class Offline(
        val unsynced: Int,
        override val lastSync: LastSyncAge,
    ) : SyncSectionState

    /** [count] changes were refused and can be put back; [parked] more wait for a newer app and cannot. */
    data class Failed(
        val count: Int,
        val parked: Int,
        override val lastSync: LastSyncAge,
    ) : SyncSectionState

    data class Rejected(
        val count: Int,
        override val lastSync: LastSyncAge,
    ) : SyncSectionState

    companion object {
        fun of(status: SyncStatus, nowMillis: Long): SyncSectionState {
            val age = LastSyncAge.of(status.lastSuccessAt, nowMillis)
            return when {
                !status.online -> Offline(status.unsynced, age)
                status.dead > 0 -> Failed(status.dead, status.parked, age)
                status.parked > 0 -> Rejected(status.parked, age)
                status.pending > 0 -> Pending(status.pending, age)
                else -> Synced(age)
            }
        }
    }
}

/** Everything not yet on the server, whatever the reason. */
val SyncStatus.unsynced: Int get() = pending + dead + parked

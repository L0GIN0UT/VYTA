package app.vyta.shared.diary

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.SyncStateStore

/**
 * Meal slots are seeded locally with `updated_at = 0` and exist on the server only once edited. Editing a
 * slot on a fresh install before the first full pull would race with the server's version, so while an
 * account owns the data and its initial pull has not finished, edits fail with [DomainError.SyncPending].
 * Without an owner (never signed in) the app is purely local and edits are always allowed.
 */
class MealSlotEditGate(
    private val guard: LocalDataGuard,
    private val syncState: SyncStateStore,
) {
    /** Null when editing is allowed, otherwise the failure to return to the caller. */
    suspend fun check(): DomainResult.Failure? =
        if (guard.ownerUserId() != null && syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE) == null) {
            DomainResult.Failure(DomainError.SyncPending)
        } else {
            null
        }
}

package app.vyta.shared.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.vyta.shared.diary.seedDefaults
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Outcome of [LocalDataGuard.onLogin]. */
enum class LoginDataOutcome {
    /**
     * No owner yet: local data created while logged out now belongs to this user (user foods get `created_by`).
     * The default meal slots are seeded in the same transaction (idempotent).
     */
    ADOPTED,

    /** Same user as before: local data kept. */
    UNCHANGED,

    /**
     * Different user: all local data, the outbox and sync state were wiped (schema kept) and the default
     * meal slots re-seeded in the same transaction.
     */
    WIPED,
}

/**
 * Guards against mixing data of two accounts in one local database. The owner user id lives in `app_meta`.
 * The sync engine (slice 4.4) must call [canSync] and refuse to push when it is false.
 *
 * Only an explicit sign-out ([onLogout]) wipes. A session that ends by itself (revoked or expired refresh token)
 * keeps the data and the outbox, so the same user's next login loses nothing.
 *
 * The profile and the goal plans are synced like the diary, so sign-out wipes them too; the same user signing back
 * in gets them from the server by the initial pull (the routing waits for it, see PlanPresence).
 */
interface LocalDataGuard {
    suspend fun ownerUserId(): String?

    /** Call on every successful login/registration, before any sync. */
    suspend fun onLogin(userId: String): LoginDataOutcome

    /** True only if the local data belongs to [userId]. */
    suspend fun canSync(userId: String): Boolean

    /**
     * Stores the "wipe pending" marker. Call it FIRST on sign-out, before the session is cleared: if the process dies
     * in between, the next start ([finishPendingWipe]) still finds the marker and wipes.
     */
    suspend fun markWipePending()

    /**
     * Call on sign-out: wipes everything the server holds a copy of (diary, foods, recipes, favourites, meal slots,
     * the profile and goal plans, the weigh-ins, the outbox and the sync state) so the phone keeps no data of the
     * account. Only the
     * owner stays, so a different user still triggers the full wipe of [onLogin], and the server's `not_before`
     * pause. Works offline. If the
     * wipe fails, the marker stays and [finishPendingWipe] repeats it on the next start and before the next [onLogin].
     * After a successful wipe the WAL file is checkpointed and truncated (outside the transaction), so the deleted
     * rows do not linger in it.
     */
    suspend fun onLogout()

    /** Repeats a sign-out wipe that did not finish; a no-op when none is pending. */
    suspend fun finishPendingWipe()
}

class SqlDelightLocalDataGuard(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
    /** Needed for the WAL checkpoint after a wipe; null skips it (nothing else changes). */
    private val driver: SqlDriver? = null,
    /**
     * Resets the per-user device state that is not in the database (reminder alarms, reminder and water settings,
     * exported files). It runs after the data wipe and BEFORE the "wipe pending" marker is cleared, so a failure
     * leaves the marker and the next start repeats the whole wipe.
     */
    private val afterWipe: suspend () -> Unit = {},
) : LocalDataGuard {
    override suspend fun ownerUserId(): String? =
        withContext(dispatcher) { database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull() }

    override suspend fun onLogin(userId: String): LoginDataOutcome {
        finishPendingWipe()
        val outcome =
            withContext(dispatcher) {
                database.transactionWithResult {
                    val owner = database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull()
                    if (owner != userId) database.appMetaQueries.upsert(OWNER_KEY, userId)
                    if (owner == null) database.foodQueries.adoptUserFoods(userId)
                    when (owner) {
                        userId -> {
                            LoginDataOutcome.UNCHANGED
                        }

                        null -> {
                            // A fresh install has no slots yet; without them the first diary entry would fail.
                            database.mealSlotQueries.seedDefaults()
                            LoginDataOutcome.ADOPTED
                        }

                        else -> {
                            wipe()
                            LoginDataOutcome.WIPED
                        }
                    }
                }
            }
        if (outcome == LoginDataOutcome.WIPED) afterWipe()
        return outcome
    }

    override suspend fun canSync(userId: String): Boolean = ownerUserId() == userId

    override suspend fun markWipePending() {
        withContext(dispatcher) { database.appMetaQueries.upsert(WIPE_PENDING_KEY, WIPE_PENDING_VALUE) }
    }

    override suspend fun onLogout() {
        // The marker is written outside the wipe on purpose: it must survive a wipe that fails and rolls back.
        withContext(dispatcher) { database.appMetaQueries.upsert(WIPE_PENDING_KEY, WIPE_PENDING_VALUE) }
        finishPendingWipe()
    }

    override suspend fun finishPendingWipe() {
        val pending =
            withContext(dispatcher) {
                database.appMetaQueries.selectValue(WIPE_PENDING_KEY).executeAsOneOrNull() != null
            }
        if (!pending) return
        withContext(dispatcher) { database.transaction { wipe(keepNotBefore = true) } }
        // Still pending here: if the reset throws, the next start repeats the wipe and the reset.
        afterWipe()
        withContext(dispatcher) {
            database.appMetaQueries.deleteKey(WIPE_PENDING_KEY)
            checkpointWal()
        }
    }

    /** Cannot run inside a transaction: moves the WAL into the main file and empties it. */
    private fun checkpointWal() {
        driver?.executeQuery(null, "PRAGMA wal_checkpoint(TRUNCATE)", { cursor ->
            QueryResult.Value(cursor.next().value)
        }, 0)
    }

    private fun wipe(keepNotBefore: Boolean = false) {
        with(database.localDataQueries) {
            wipeOutbox()
            wipeWater()
            wipeDiaryEntries()
            wipeDiaryDays()
            wipeRecipeItems()
            wipeRecipes()
            wipeFavorites()
            wipeFoodUnits()
            wipeFoods()
            wipePendingLookups()
            wipeCatalogMissing()
            wipeMealSlots()
            wipeGoalPlans()
            wipeProfile()
            wipeWeight()
            if (keepNotBefore) wipeSyncStateKeepingNotBefore() else wipeSyncState()
        }
        database.appMetaQueries.deleteKey(NORM_DISMISSED_KEY)
        database.appMetaQueries.deleteKey(NORM_REOPENED_KEY)
        database.mealSlotQueries.seedDefaults()
    }
}

/** `app_meta` key holding the user id that owns the local data. */
internal const val OWNER_KEY = "owner_user_id"

/** `app_meta` key of the day the user last declined a norm proposal (ADR-0015); local only, wiped with the data. */
internal const val NORM_DISMISSED_KEY = "norm_suggestion_dismissed_on"

/** `app_meta` key of the plan row (`id:updatedAt`) whose norm review was reopened by an undone accept; local only. */
internal const val NORM_REOPENED_KEY = "norm_suggestion_reopened_for"

/** `app_meta` key set while a sign-out wipe has not finished. */
internal const val WIPE_PENDING_KEY = "wipe_pending"
private const val WIPE_PENDING_VALUE = "1"

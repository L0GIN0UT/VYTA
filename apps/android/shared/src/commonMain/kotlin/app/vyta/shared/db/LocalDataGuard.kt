package app.vyta.shared.db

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
 */
interface LocalDataGuard {
    suspend fun ownerUserId(): String?

    /** Call on every successful login/registration, before any sync. */
    suspend fun onLogin(userId: String): LoginDataOutcome

    /** True only if the local data belongs to [userId]. */
    suspend fun canSync(userId: String): Boolean
}

class SqlDelightLocalDataGuard(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
) : LocalDataGuard {
    override suspend fun ownerUserId(): String? =
        withContext(dispatcher) { database.appMetaQueries.selectValue(OWNER_KEY).executeAsOneOrNull() }

    override suspend fun onLogin(userId: String): LoginDataOutcome =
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

    override suspend fun canSync(userId: String): Boolean = ownerUserId() == userId

    private fun wipe() {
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
            wipeMealSlots()
            wipeSyncState()
            wipeGoalPlans()
            wipeProfile()
        }
        database.mealSlotQueries.seedDefaults()
    }
}

/** `app_meta` key holding the user id that owns the local data. */
internal const val OWNER_KEY = "owner_user_id"

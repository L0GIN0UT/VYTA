package app.vyta.shared.db

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Outcome of [LocalDataGuard.onLogin]. */
enum class LoginDataOutcome {
    /** No owner yet: the local data (created while logged out) now belongs to this user. */
    ADOPTED,

    /** Same user as before: local data kept. */
    UNCHANGED,

    /** Different user: all local data and the outbox were wiped (schema kept); the caller must re-seed meal slots. */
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
                when (owner) {
                    userId -> {
                        LoginDataOutcome.UNCHANGED
                    }

                    null -> {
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
        }
    }

    private companion object {
        const val OWNER_KEY = "owner_user_id"
    }
}

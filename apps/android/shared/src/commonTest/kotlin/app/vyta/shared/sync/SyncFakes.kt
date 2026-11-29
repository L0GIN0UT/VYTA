package app.vyta.shared.sync

import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.LoginDataOutcome

/** Records the calls in order so tests can assert sequencing against other fakes. */
class RecordingSyncScheduler(
    private val journal: MutableList<String> = mutableListOf(),
) : SyncScheduler {
    var syncRequests = 0
    var periodicRequests = 0
    var cancellations = 0

    override fun requestSync() {
        syncRequests++
        journal += "requestSync"
    }

    var delayedRequests = mutableListOf<Long>()

    override fun requestSyncAfter(delaySeconds: Long) {
        delayedRequests += delaySeconds
        journal += "requestSyncAfter($delaySeconds)"
    }

    override fun schedulePeriodic() {
        periodicRequests++
        journal += "schedulePeriodic"
    }

    override fun cancelAll() {
        cancellations++
        journal += "cancelAll"
    }
}

class RecordingLocalDataGuard(
    private val journal: MutableList<String> = mutableListOf(),
    private val outcome: LoginDataOutcome = LoginDataOutcome.ADOPTED,
    private val failure: Exception? = null,
) : LocalDataGuard {
    val logins = mutableListOf<String>()

    override suspend fun ownerUserId(): String? = logins.lastOrNull()

    override suspend fun onLogin(userId: String): LoginDataOutcome {
        journal += "onLogin($userId)"
        failure?.let { throw it }
        logins += userId
        return outcome
    }

    override suspend fun canSync(userId: String): Boolean = ownerUserId() == userId

    override suspend fun markWipePending() {
        journal += "markWipePending"
    }

    override suspend fun onLogout() {
        journal += "onLogout"
    }

    override suspend fun finishPendingWipe() {
        journal += "finishPendingWipe"
    }
}

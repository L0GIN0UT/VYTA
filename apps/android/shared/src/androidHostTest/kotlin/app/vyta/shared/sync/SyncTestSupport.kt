package app.vyta.shared.sync

import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.User
import app.vyta.shared.auth.VerifiedToken
import app.vyta.shared.db.Outbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Scripted [SyncApi]: records calls and answers with whatever the handlers return. */
class ScriptedSyncApi : SyncApi {
    val pushes = mutableListOf<List<PushOpDto>>()
    val pulls = mutableListOf<Pair<String?, Int>>()

    var pushHandler: (List<PushOpDto>) -> SyncResult<PushResponse> = { ops -> SyncResult.Success(allApplied(ops)) }
    var pullHandler: (String?, Int) -> SyncResult<PullResponse> = { cursor, _ ->
        SyncResult.Success(PullResponse(emptyList(), cursor ?: "c0", false))
    }

    override suspend fun push(ops: List<PushOpDto>): SyncResult<PushResponse> {
        pushes += ops
        return pushHandler(ops)
    }

    override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> {
        pulls += cursor to limit
        return pullHandler(cursor, limit)
    }
}

fun allApplied(ops: List<PushOpDto>) =
    PushResponse(ops.map { PushResultDto(it.opId, PushStatus.APPLIED, updatedAt = 1L) }, serverTime = 1L)

fun result(
    opId: String,
    status: String,
    code: String? = null,
) = PushResultDto(opId, status, 1L, code)

fun Outbox.toPushOp() = PushOpDto(op_id, entity, entity_id, op_type, JsonObject(mapOf("n" to JsonPrimitive(seq))))

class RecordingSyncLogger : SyncLogger {
    val messages = mutableListOf<String>()

    override fun warn(message: String) {
        messages += message
    }
}

/** Auth fake exposing only the session state; the sync engine reads nothing else. */
class FakeAuthRepository(
    initial: SessionState = SessionState.SignedOut,
    /** Completed by default; a test can hold it to simulate a session that is not restored yet. */
    val restored: CompletableDeferred<Unit> = CompletableDeferred(Unit),
) : AuthRepository {
    private val state = MutableStateFlow(initial)
    override val currentUser: StateFlow<SessionState> get() = state

    fun signIn(userId: String) {
        state.value = SessionState.SignedIn(User(userId, "$userId@vyta.test", "user"))
    }

    fun signOut() {
        state.value = SessionState.SignedOut
    }

    override suspend fun restore() = Unit

    override suspend fun awaitRestored() = restored.await()

    override suspend fun registerStart(inviteCode: String, email: String): AuthResult<Unit> = offline()

    override suspend fun registerVerify(email: String, code: String): AuthResult<VerifiedToken> = offline()

    override suspend fun registerComplete(token: VerifiedToken, password: String): AuthResult<User> = offline()

    override suspend fun passwordForgot(email: String): AuthResult<Unit> = offline()

    override suspend fun passwordVerify(email: String, code: String): AuthResult<VerifiedToken> = offline()

    override suspend fun passwordReset(token: VerifiedToken, newPassword: String): AuthResult<Unit> = offline()

    private fun offline() = AuthResult.Failure(AuthError.Network)

    override suspend fun login(email: String, password: String): AuthResult<User> =
        AuthResult.Failure(AuthError.Network)

    override suspend fun logout() = signOut()
}

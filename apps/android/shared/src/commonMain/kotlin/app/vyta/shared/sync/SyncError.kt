package app.vyta.shared.sync

sealed interface SyncError {
    /** Transport failure: offline, timeout, DNS. Never the op's fault. */
    data object Network : SyncError

    /** The session is gone (refresh failed); the user has to sign in again. */
    data object Unauthorized : SyncError

    data class RateLimited(
        val retryAfterSeconds: Long?,
    ) : SyncError

    /** The cursor is ahead of the server history (restored backup); pull again from the start. */
    data object CursorReset : SyncError

    data object InvalidCursor : SyncError

    /** Any other non-2xx answer (5xx, 413, unexpected 4xx); [retryAfterSeconds] comes from `Retry-After`. */
    data class Server(
        val status: Int,
        val retryAfterSeconds: Long? = null,
    ) : SyncError

    /**
     * The server refused the request body with one of our own problem+json answers (400/413/422 with a `code`):
     * the only failure that may be bisected down to a single poisoned op and dead-lettered.
     */
    data class BodyRejected(
        val status: Int,
        val code: String,
    ) : SyncError

    /** The signed-in user or the owner of the local data changed while a sync was running; nothing was written. */
    data object OwnerChanged : SyncError

    /** The answer did not match the protocol (undecodable body, results that do not match the ops). */
    data class Protocol(
        val reason: String,
    ) : SyncError

    /** Local database failure while applying; [reason] is the exception class name only. */
    data class Storage(
        val reason: String,
    ) : SyncError
}

sealed interface SyncResult<out T> {
    data class Success<T>(
        val value: T,
    ) : SyncResult<T>

    data class Failure(
        val error: SyncError,
    ) : SyncResult<Nothing>
}

private const val STATUS_UNAUTHORIZED = 401
private const val STATUS_CONFLICT = 409
private const val STATUS_UNPROCESSABLE = 422
private const val STATUS_RATE_LIMITED = 429
private val BODY_REJECTED_STATUSES = setOf(400, 413, 422)

/** Maps an HTTP status and the problem `code` to a typed error. */
fun mapSyncProblem(
    status: Int,
    code: String?,
    retryAfterSeconds: Long? = null,
): SyncError =
    when {
        status == STATUS_UNAUTHORIZED -> SyncError.Unauthorized
        status == STATUS_RATE_LIMITED || code == "rate_limited" -> SyncError.RateLimited(retryAfterSeconds)
        status == STATUS_CONFLICT && code == "cursor_reset" -> SyncError.CursorReset
        status == STATUS_UNPROCESSABLE && code == "invalid_cursor" -> SyncError.InvalidCursor
        status in BODY_REJECTED_STATUSES && code != null -> SyncError.BodyRejected(status, code)
        else -> SyncError.Server(status, retryAfterSeconds)
    }

/**
 * Failures that say nothing about the operations themselves (overload, outage, timeouts, rate limits, and every
 * non-2xx without our problem+json body such as 403, 404, 405 or 3xx): the request, not an op, is at fault.
 * They count attempts for diagnostics and are retried; they never dead-letter an op.
 */
fun SyncError.isTransient(): Boolean =
    when (this) {
        SyncError.Network, is SyncError.RateLimited, is SyncError.Server -> true
        else -> false
    }

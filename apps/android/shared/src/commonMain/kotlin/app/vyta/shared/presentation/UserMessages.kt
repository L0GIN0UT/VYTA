package app.vyta.shared.presentation

import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * App-level notices that outlive the screen that caused them (a snackbar after leaving the editor). They carry
 * typed data only; the UI layer turns them into Russian text from resources.
 */
sealed interface UserMessage {
    /** An entry was added to [slotKey]; [entryId] allows an undo action. */
    data class EntryLogged(
        val entryId: String,
        val slotKey: String,
        val kcal: Int,
        /** The day was already closed: it stays closed and the notice says its total was updated. */
        val dayClosed: Boolean = false,
    ) : UserMessage

    /** A meal or a whole day was copied onto [date]. */
    data class Copied(
        val date: kotlinx.datetime.LocalDate,
    ) : UserMessage

    data object EntryDeleted : UserMessage

    data object SyncRetried : UserMessage

    /** "Отправить" on the unsent strip: a sync run was asked for. */
    data object SendStarted : UserMessage

    /** "Отменить" on a logged entry did not work (it was already gone or the write failed). */
    data object UndoFailed : UserMessage

    /** The password was changed; the server signed the account out on every other device. */
    data object PasswordChanged : UserMessage

    /** An own food was offered to the shared catalog; the request is stored and goes out when the network allows. */
    data object ShareRequestSaved : UserMessage
}

/**
 * Process-wide mailbox with a single consumer (the main scaffold). Buffered, so a message posted while the
 * consumer is not collecting (rotation, screen change) is delivered once, not lost and not repeated. A message
 * that does not fit the buffer is dropped and logged (class name only, never data).
 */
class UserMessages(
    private val logger: SyncLogger,
) {
    private val channel = Channel<UserMessage>(Channel.BUFFERED)

    val messages: Flow<UserMessage> = channel.receiveAsFlow()

    fun post(message: UserMessage) {
        if (channel.trySend(message).isFailure) logger.warn("user message dropped: ${message::class.simpleName}")
    }

    /** Drops everything not shown yet, e.g. when the session ends: a new user must not see the old one's notices. */
    fun clear() {
        while (channel.tryReceive().isSuccess) {
            // Draining on purpose.
        }
    }
}

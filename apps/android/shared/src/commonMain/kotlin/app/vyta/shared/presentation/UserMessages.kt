package app.vyta.shared.presentation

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
    ) : UserMessage

    data object EntryDeleted : UserMessage

    data object SyncRetried : UserMessage
}

/**
 * Process-wide mailbox with a single consumer (the main scaffold). Buffered, so a message posted while the
 * consumer is not collecting (rotation, screen change) is delivered once, not lost and not repeated.
 */
class UserMessages {
    private val channel = Channel<UserMessage>(Channel.BUFFERED)

    val messages: Flow<UserMessage> = channel.receiveAsFlow()

    fun post(message: UserMessage) {
        channel.trySend(message)
    }
}

package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class UserMessagesTest {
    private val logger = RecordingLogger()

    @Test
    fun aMessagePostedBeforeAnyoneListensIsDeliveredOnce() =
        runTest {
            val messages = UserMessages(logger)
            messages.post(UserMessage.SyncRetried)

            messages.messages.test {
                assertEquals(UserMessage.SyncRetried, awaitItem())
                expectNoEvents()
            }
        }

    @Test
    fun messagesKeepTheirOrder() =
        runTest {
            val messages = UserMessages(logger)
            messages.post(UserMessage.EntryLogged("e-1", "lunch", 480))
            messages.post(UserMessage.EntryDeleted)

            messages.messages.test {
                assertEquals(UserMessage.EntryLogged("e-1", "lunch", 480), awaitItem())
                assertEquals(UserMessage.EntryDeleted, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun aFullMailboxDropsTheNewMessageAndLogsItWithoutData() =
        runTest {
            val messages = UserMessages(logger)
            repeat(200) { messages.post(UserMessage.EntryLogged("e-$it", "lunch", it)) }

            assertEquals(true, logger.lines.isNotEmpty())
            assertEquals(true, logger.lines.all { it == "user message dropped: EntryLogged" })
        }

    @Test
    fun clearDropsPendingMessages() =
        runTest {
            val messages = UserMessages(logger)
            messages.post(UserMessage.SyncRetried)

            messages.clear()

            messages.messages.test { expectNoEvents() }
        }
}

private class RecordingLogger : SyncLogger {
    val lines = mutableListOf<String>()

    override fun warn(message: String) {
        lines += message
    }
}

package app.vyta.shared.presentation

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class UserMessagesTest {
    @Test
    fun aMessagePostedBeforeAnyoneListensIsDeliveredOnce() =
        runTest {
            val messages = UserMessages()
            messages.post(UserMessage.SyncRetried)

            messages.messages.test {
                assertEquals(UserMessage.SyncRetried, awaitItem())
                expectNoEvents()
            }
        }

    @Test
    fun messagesKeepTheirOrder() =
        runTest {
            val messages = UserMessages()
            messages.post(UserMessage.EntryLogged("e-1", "lunch", 480))
            messages.post(UserMessage.EntryDeleted)

            messages.messages.test {
                assertEquals(UserMessage.EntryLogged("e-1", "lunch", 480), awaitItem())
                assertEquals(UserMessage.EntryDeleted, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
}

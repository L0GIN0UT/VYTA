package app.vyta.ui.messages

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.UserMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class UserMessageTextsTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun kcal(text: String) = resources.getString(R.string.message_kcal, text)

    private fun logged(headline: Int, kcalText: String) =
        resources.getString(R.string.message_entry_logged, resources.getString(headline), kcal(kcalText))

    @Test
    fun aLoggedEntryReadsAsAFinishedSentenceWithTheMealAndTheCalories() {
        assertEquals(
            logged(R.string.message_logged_lunch, "480"),
            UserMessage.EntryLogged("e", "lunch", 480).toText(resources),
        )
        // Thousands are grouped with a no-break space.
        assertEquals(
            logged(R.string.message_logged_breakfast, "1 480"),
            UserMessage.EntryLogged("e", "breakfast", 1480).toText(resources),
        )
        assertEquals(
            logged(R.string.message_logged_dinner, "700"),
            UserMessage.EntryLogged("e", "dinner", 700).toText(resources),
        )
        assertEquals(
            logged(R.string.message_logged_snack, "90"),
            UserMessage.EntryLogged("e", "snack", 90).toText(resources),
        )
    }

    @Test
    fun aCustomSlotGetsTheGenericWording() {
        assertEquals(
            logged(R.string.message_logged_generic, "90"),
            UserMessage.EntryLogged("e", "custom-1", 90).toText(resources),
        )
    }

    @Test
    fun otherMessagesHaveTheirOwnText() {
        assertEquals(resources.getString(R.string.message_entry_deleted), UserMessage.EntryDeleted.toText(resources))
        assertEquals(resources.getString(R.string.message_sync_retried), UserMessage.SyncRetried.toText(resources))
    }

    @Test
    fun onlyALoggedEntryOffersToUndo() {
        assertEquals(
            resources.getString(R.string.action_undo),
            UserMessage.EntryLogged("e", "lunch", 1).actionLabel(resources),
        )
        assertNull(UserMessage.EntryDeleted.actionLabel(resources))
        assertNull(UserMessage.SyncRetried.actionLabel(resources))
        assertNull(UserMessage.SendStarted.actionLabel(resources))
        assertEquals(resources.getString(R.string.message_send_started), UserMessage.SendStarted.toText(resources))
    }
}

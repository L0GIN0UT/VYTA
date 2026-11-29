package app.vyta.ui.messages

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.UserMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class UserMessageTextsTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun kcal(text: String) = resources.getString(R.string.message_kcal, text)

    @Test
    fun aLoggedEntryNamesTheDefaultSlotAndFormatsTheCalories() {
        assertEquals(
            resources.getString(
                R.string.message_entry_logged_slot,
                resources.getString(R.string.slot_lunch),
                kcal("480"),
            ),
            UserMessage.EntryLogged("e", "lunch", 480).toText(resources),
        )
        // Thousands are grouped with a no-break space.
        assertEquals(
            resources.getString(
                R.string.message_entry_logged_slot,
                resources.getString(R.string.slot_breakfast),
                kcal("1 480"),
            ),
            UserMessage.EntryLogged("e", "breakfast", 1480).toText(resources),
        )
    }

    @Test
    fun aCustomSlotGetsTheGenericWording() {
        assertEquals(
            resources.getString(R.string.message_entry_logged, kcal("90")),
            UserMessage.EntryLogged("e", "custom-1", 90).toText(resources),
        )
    }

    @Test
    fun otherMessagesHaveTheirOwnText() {
        assertEquals(resources.getString(R.string.message_entry_deleted), UserMessage.EntryDeleted.toText(resources))
        assertEquals(resources.getString(R.string.message_sync_retried), UserMessage.SyncRetried.toText(resources))
    }
}

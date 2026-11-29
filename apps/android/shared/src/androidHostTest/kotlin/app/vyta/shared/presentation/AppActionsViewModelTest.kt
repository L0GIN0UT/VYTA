package app.vyta.shared.presentation

import app.cash.turbine.test
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.presentation.app.AppActionsViewModel
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class AppActionsViewModelTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun viewModel() = AppActionsViewModel(DeleteDiaryEntry(env.diary), messages)

    @Test
    fun undoingALoggedEntryDeletesIt() =
        runTest {
            val entry = add(food().id, 100.0)

            viewModel().undoEntry(entry.id)

            assertEquals(0, env.diary.entries(DAY).size)
            messages.messages.test { expectNoEvents() }
        }

    @Test
    fun undoingAnEntryThatIsGoneTellsTheUserInsteadOfFailingSilently() =
        runTest {
            viewModel().undoEntry("no-such-entry")

            messages.messages.test {
                assertEquals(UserMessage.UndoFailed, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertNull(env.diary.entries(DAY).firstOrNull())
        }
}

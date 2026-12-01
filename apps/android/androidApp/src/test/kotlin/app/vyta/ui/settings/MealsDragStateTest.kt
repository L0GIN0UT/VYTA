package app.vyta.ui.settings

import androidx.compose.animation.core.snap
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ROW = 64f
private const val GAP = 8f

/** The drag state without any UI: three rows of 64 with an 8 gap, slots at 0, 72 and 144. */
@OptIn(ExperimentalCoroutinesApi::class)
class MealsDragStateTest {
    private val drops = mutableListOf<Pair<String, Int>>()
    private var clock = 0L
    private val frames =
        object : MonotonicFrameClock {
            private var nanos = 0L

            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                nanos += FRAME_NANOS
                return onFrame(nanos)
            }
        }
    private val keys = listOf("a", "b", "c")

    private fun state() =
        MealsDragState(GAP, CoroutineScope(UnconfinedTestDispatcher() + frames), now = { clock }) { key, index ->
            drops += key to index
        }.also { state ->
            state.motion = snap()
            keys.forEach { state.measured(it, ROW) }
            state.sync(keys, failed = false)
        }

    @Test
    fun theHeldRowCannotLeaveTheList() {
        val state = state()
        state.start("b")

        state.dragBy(-1_000f)
        assertEquals(-(ROW + GAP), state.offset)
        state.dragBy(5_000f)
        assertEquals(ROW + GAP, state.offset)
    }

    @Test
    fun droppingOnANewSlotReordersOnceAndReportsIt() {
        val state = state()
        state.start("a")
        state.dragBy(80f)
        // The row below makes room while the first one hovers over its slot.
        assertEquals(-(ROW + GAP), state.shiftOf("b"))

        state.end()

        assertEquals(listOf("a" to 1), drops)
        assertEquals(listOf("b", "a", "c"), state.order)
        assertNull(state.draggedKey)
    }

    @Test
    fun droppingOnItsOwnSlotReportsNothing() {
        val state = state()
        state.start("b")
        state.dragBy(10f)

        state.end()

        assertTrue(drops.isEmpty(), "no MoveTo, no haptic")
        assertEquals(keys, state.order)
    }

    @Test
    fun theNewOrderIsKeptUntilTheStoredOneArrives() {
        val state = state()
        state.start("a")
        state.dragBy(80f)
        state.end()

        state.sync(keys, failed = false) // the database has not caught up yet
        assertEquals(listOf("b", "a", "c"), state.order)

        state.sync(listOf("b", "a", "c"), failed = false)
        assertEquals(listOf("b", "a", "c"), state.order)
    }

    @Test
    fun aFailedWriteRollsTheRowsBack() {
        val state = state()
        state.start("a")
        state.dragBy(80f)
        state.end()

        state.sync(keys, failed = true)

        assertEquals(keys, state.order)
    }

    @Test
    fun theTapThatEndsADragIsNotAClickButALaterOneIs() {
        val state = state()
        assertFalse(state.justDragged())
        state.start("a")
        assertTrue(state.justDragged(), "while held")
        clock = 1_000
        state.end()

        clock = 1_200
        assertTrue(state.justDragged())
        clock = 1_500
        assertFalse(state.justDragged())
    }
}

private const val FRAME_NANOS = 16_000_000L

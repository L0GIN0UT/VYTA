package app.vyta.shared.presentation.profile

import kotlin.test.Test
import kotlin.test.assertEquals

class ReorderMathTest {
    // Four rows of 64 with an 8 gap: tops 0, 72, 144, 216.
    private val heights = listOf(64f, 64f, 64f, 64f)
    private val gap = 8f

    @Test
    fun aRowNotMovedStaysWhereItWas() {
        assertEquals(1, ReorderMath.targetIndex(heights, gap, from = 1, dragOffset = 0f))
        assertEquals(1, ReorderMath.targetIndex(heights, gap, from = 1, dragOffset = 20f))
    }

    @Test
    fun draggingDownPastTheNextRowsCentreMovesItOneSlot() {
        // Centre of row 1 is 104; the centre of row 2 is 176. Past the boundary between them (140).
        assertEquals(1, ReorderMath.targetIndex(heights, gap, from = 1, dragOffset = 35f))
        assertEquals(2, ReorderMath.targetIndex(heights, gap, from = 1, dragOffset = 37f))
    }

    @Test
    fun draggingUpPastThePreviousBoundaryMovesItOneSlotUp() {
        assertEquals(2, ReorderMath.targetIndex(heights, gap, from = 2, dragOffset = -35f))
        assertEquals(1, ReorderMath.targetIndex(heights, gap, from = 2, dragOffset = -37f))
        assertEquals(0, ReorderMath.targetIndex(heights, gap, from = 2, dragOffset = -120f))
    }

    @Test
    fun theTargetIsClampedToTheListEnds() {
        assertEquals(0, ReorderMath.targetIndex(heights, gap, from = 3, dragOffset = -5_000f))
        assertEquals(3, ReorderMath.targetIndex(heights, gap, from = 0, dragOffset = 5_000f))
    }

    @Test
    fun rowsOfDifferentHeightsAreMeasuredByTheirOwnSpans() {
        val mixed = listOf(64f, 120f, 64f)
        // Tops 0, 72, 200. Dragging row 0 down by 100 puts its centre at 132: inside row 1 (72..192).
        assertEquals(1, ReorderMath.targetIndex(mixed, gap, from = 0, dragOffset = 100f))
        assertEquals(2, ReorderMath.targetIndex(mixed, gap, from = 0, dragOffset = 200f))
    }

    @Test
    fun rowsBetweenTheOldAndTheNewSlotMakeRoomByOneRowAndGap() {
        val moved = heights[1] + gap
        // Row 0 dragged to slot 2: rows 1 and 2 move up.
        assertEquals(0f, ReorderMath.shiftOf(0, from = 0, to = 2, heights, gap))
        assertEquals(-moved, ReorderMath.shiftOf(1, from = 0, to = 2, heights, gap))
        assertEquals(-moved, ReorderMath.shiftOf(2, from = 0, to = 2, heights, gap))
        assertEquals(0f, ReorderMath.shiftOf(3, from = 0, to = 2, heights, gap))
        // Row 3 dragged to slot 1: rows 1 and 2 move down.
        assertEquals(moved, ReorderMath.shiftOf(1, from = 3, to = 1, heights, gap))
        assertEquals(moved, ReorderMath.shiftOf(2, from = 3, to = 1, heights, gap))
        assertEquals(0f, ReorderMath.shiftOf(0, from = 3, to = 1, heights, gap))
    }

    @Test
    fun nothingShiftsWhileTheRowIsOverItsOwnSlot() {
        heights.indices.forEach { assertEquals(0f, ReorderMath.shiftOf(it, from = 1, to = 1, heights, gap)) }
    }

    @Test
    fun movingAKeyReordersTheListAndIgnoresUnknownOrSameSlot() {
        val keys = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), ReorderMath.moved(keys, "a", 2))
        assertEquals(listOf("d", "a", "b", "c"), ReorderMath.moved(keys, "d", 0))
        assertEquals(keys, ReorderMath.moved(keys, "b", 1))
        assertEquals(keys, ReorderMath.moved(keys, "zzz", 2))
        assertEquals(keys, ReorderMath.moved(keys, "a", 9))
    }

    @Test
    fun theTopOfASlotIsTheHeightOfTheRowsAboveItPlusTheirGaps() {
        val mixed = listOf(64f, 120f, 64f)
        assertEquals(0f, ReorderMath.slotTop(mixed, gap, 0))
        assertEquals(72f, ReorderMath.slotTop(mixed, gap, 1))
        assertEquals(200f, ReorderMath.slotTop(mixed, gap, 2))
    }
}

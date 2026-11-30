package app.vyta.shared.common

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MutableClock(
    var millis: Long = START_MILLIS,
) : AppClock {
    override fun nowMillis(): Long = millis

    override fun timeZone(): TimeZone = TimeZone.UTC

    companion object {
        /** 2026-03-10T12:00:00Z */
        const val START_MILLIS = 1_773_144_000_000L
    }
}

class UuidV7Test {
    private val pattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun hasV7FormatAndEncodesClockTimestamp() {
        val id = UuidV7Generator(MutableClock(0x0123456789ABL)).newId()
        assertTrue(pattern.matches(id), id)
        assertEquals("01234567-89ab", id.substring(0, 13))
    }

    @Test
    fun laterTimestampSortsLater() {
        val clock = MutableClock()
        val generator = UuidV7Generator(clock)
        val ids =
            (1..50).map {
                clock.millis += 1
                generator.newId()
            }
        assertEquals(ids.sorted(), ids)
    }

    @Test
    fun idsOfTheSameMillisecondStillSortInCreationOrder() {
        val generator = UuidV7Generator(MutableClock())
        val ids = (1..5_000).map { generator.newId() } // more than one 12-bit counter's worth: the counter overflows
        assertEquals(ids.sorted(), ids)
        assertEquals(5_000, ids.toSet().size)
    }

    @Test
    fun aClockThatGoesBackwardsNeverMakesIdsGoBackwards() {
        val clock = MutableClock()
        val generator = UuidV7Generator(clock)
        val first = generator.newId()
        clock.millis -= 5_000
        assertTrue(generator.newId() > first)
    }

    @Test
    fun idsAreUnique() {
        val generator = UuidV7Generator(MutableClock())
        assertEquals(1000, (1..1000).map { generator.newId() }.toSet().size)
    }

    @Test
    fun updatedAtIsStrictlyMonotonic() {
        assertEquals(100, nextUpdatedAt(100, null))
        assertEquals(101, nextUpdatedAt(100, 100))
        assertEquals(51, nextUpdatedAt(10, 50)) // device clock went backwards
        assertEquals(200, nextUpdatedAt(200, 100))
    }
}

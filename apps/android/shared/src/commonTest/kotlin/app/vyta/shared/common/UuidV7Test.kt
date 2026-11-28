package app.vyta.shared.common

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UuidV7Test {
    private val pattern = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun hasV7FormatAndEncodesTimestamp() {
        val id = uuidV7(0x0123456789ABL, Random(1))
        assertTrue(pattern.matches(id), id)
        assertEquals("01234567-89ab", id.substring(0, 13))
    }

    @Test
    fun laterTimestampSortsLater() {
        val random = Random(2)
        val ids = (1L..50L).map { uuidV7(1_700_000_000_000L + it, random) }
        assertEquals(ids.sorted(), ids)
    }

    @Test
    fun idsAreUnique() {
        val random = Random(3)
        assertEquals(1000, (1..1000).map { uuidV7(1L, random) }.toSet().size)
    }
}

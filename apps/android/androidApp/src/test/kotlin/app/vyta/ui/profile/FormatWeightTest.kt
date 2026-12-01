package app.vyta.ui.profile

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatWeightTest {
    @Test
    fun aWholeWeightHasNoDecimalPart() {
        assertEquals("81", formatWeight(81.0))
        assertEquals("72", formatWeight(71.96))
    }

    @Test
    fun aFractionalWeightKeepsOneDecimal() {
        assertEquals("78,4", formatWeight(78.4))
        assertEquals("78,5", formatWeight(78.45))
    }
}

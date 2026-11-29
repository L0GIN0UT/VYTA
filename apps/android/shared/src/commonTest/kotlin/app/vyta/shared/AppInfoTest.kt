package app.vyta.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class AppInfoTest {
    @Test
    fun versionLabelContainsNameAndVersion() {
        assertEquals("VYTA v0.1.0", AppInfo.versionLabel("0.1.0"))
    }

    @Test
    fun versionLabelTrimsWhitespace() {
        assertEquals("VYTA v1.2.3", AppInfo.versionLabel(" 1.2.3 "))
    }
}

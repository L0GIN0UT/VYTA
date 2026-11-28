package app.vyta

import app.vyta.shared.AppInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class AppIdTest {
    @Test
    fun sharedModuleIsWiredIntoApp() {
        assertEquals("VYTA v0.1.0", AppInfo.versionLabel("0.1.0"))
    }
}

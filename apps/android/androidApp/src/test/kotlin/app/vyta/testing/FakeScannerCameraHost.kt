package app.vyta.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.vyta.shared.scanner.ScanOutcome
import app.vyta.ui.scanner.CameraSession
import app.vyta.ui.scanner.ScannerCameraHost

/**
 * A camera that shows nothing and reads what the test tells it to: Robolectric has no camera. It keeps the last
 * [CameraSession] the screen gave it, so a test can see whether reading is on and report a code or a failure the
 * way the real analyzer would (a code only while reading is on).
 */
class FakeScannerCameraHost : ScannerCameraHost {
    var session: CameraSession? = null
        private set

    /** The screen is asking the camera to read codes right now. */
    val isAnalyzing: Boolean get() = session?.analyzing == true

    @Composable
    override fun Camera(session: CameraSession, modifier: Modifier) {
        this.session = session
        Box(modifier)
    }

    /** What the analyzer does when it reads a code: hands it on, once, and stops until the screen asks again. */
    fun read(outcome: ScanOutcome) {
        val current = checkNotNull(session) { "the camera is not on screen" }
        check(current.analyzing) { "the screen is not reading codes now" }
        current.onOutcome(outcome)
    }

    fun failToStart() = checkNotNull(session).onFailure()

    fun reportFlash(available: Boolean) = checkNotNull(session).onTorchAvailable(available)
}

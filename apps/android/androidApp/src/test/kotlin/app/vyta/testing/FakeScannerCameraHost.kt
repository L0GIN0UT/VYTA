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

    private var selfDisabled = false
    private var lastAnalyzing = false

    /** Codes are being read: the screen asks for it and the analyzer has not switched itself off after a read. */
    val isAnalyzing: Boolean get() = session?.analyzing == true && !selfDisabled

    @Composable
    override fun Camera(session: CameraSession, modifier: Modifier) {
        // Like the real analyzer: asking again after "not reading" starts a new read.
        if (session.analyzing && !lastAnalyzing) selfDisabled = false
        lastAnalyzing = session.analyzing
        this.session = session
        Box(modifier)
    }

    /**
     * What the analyzer does when it reads a code: hands it on once and switches itself off, until the screen has
     * stopped asking and asks again.
     */
    fun read(outcome: ScanOutcome) {
        val current = checkNotNull(session) { "the camera is not on screen" }
        check(isAnalyzing) { "the screen is not reading codes now" }
        selfDisabled = true
        current.onOutcome(outcome)
    }

    fun failToStart() = checkNotNull(session).onFailure()

    fun reportFlash(available: Boolean) = checkNotNull(session).onTorchAvailable(available)
}

package app.vyta.ui.scanner

import android.graphics.Rect
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import app.vyta.shared.scanner.PixelRect
import app.vyta.shared.scanner.ScanFrameProcessor
import app.vyta.shared.scanner.ScanOutcome
import app.vyta.shared.scanner.ViewfinderCrop
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Where the viewfinder frame lies in the preview view, both in view pixels. */
class ViewfinderGeometry(
    val frame: PixelRect,
    val viewWidth: Int,
    val viewHeight: Int,
)

/**
 * Feeds camera frames to the shared [ScanFrameProcessor] on the analysis thread. [ImageAnalysis] is set to keep
 * only the latest frame, so a slow decode drops frames instead of queueing them. Every frame is closed, whatever
 * happens (an unclosed frame stalls the camera). The raw text of a code never leaves the processor: only a
 * [ScanOutcome] (a GTIN) is handed on, on the main thread.
 */
class BarcodeAnalyzer(
    private val processor: ScanFrameProcessor<ImageProxy>,
    private val geometry: AtomicReference<ViewfinderGeometry?>,
    private val onOutcome: (ScanOutcome) -> Unit,
    private val postToMain: (() -> Unit) -> Unit,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : ImageAnalysis.Analyzer {
    private val enabled = AtomicBoolean(false)
    private val resumeRequested = AtomicBoolean(false)

    /** The screen wants codes read now (on) or not (a sheet is up, the camera is hidden). */
    fun setEnabled(on: Boolean) {
        // Turning on starts a fresh read: the processor is told on the analysis thread, which owns it.
        val wasOn = enabled.getAndSet(on)
        if (on && !wasOn) resumeRequested.set(true)
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (!enabled.get()) return
            if (resumeRequested.getAndSet(false)) processor.resume()
            cropToViewfinder(image)
            processor.process(image, now())?.let { outcome ->
                // Nothing more is read until the screen asks again.
                enabled.set(false)
                postToMain { onOutcome(outcome) }
            }
        } finally {
            image.close()
        }
    }

    private fun cropToViewfinder(image: ImageProxy) {
        val view = geometry.get() ?: return
        val region =
            ViewfinderCrop.region(
                imageWidth = image.width,
                imageHeight = image.height,
                rotationDegrees = image.imageInfo.rotationDegrees,
                viewWidth = view.viewWidth,
                viewHeight = view.viewHeight,
                frame = view.frame,
            )
        image.setCropRect(Rect(region.left, region.top, region.right, region.bottom))
    }
}

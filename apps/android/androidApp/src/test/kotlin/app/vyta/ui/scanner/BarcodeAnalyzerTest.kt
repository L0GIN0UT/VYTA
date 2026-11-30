package app.vyta.ui.scanner

import android.graphics.Rect
import android.media.Image
import androidx.camera.core.CameraState
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.impl.TagBundle
import androidx.camera.core.impl.utils.ExifData
import app.vyta.shared.barcode.Symbology
import app.vyta.shared.scanner.BarcodeDecoder
import app.vyta.shared.scanner.DecodedBarcode
import app.vyta.shared.scanner.PixelRect
import app.vyta.shared.scanner.ScanFrameProcessor
import app.vyta.shared.scanner.ScanOutcome
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A camera frame that records whether it was closed and which crop was set; nothing else of it is used. */
private class FakeImage(
    private val rotation: Int = 0,
) : ImageProxy {
    var closed = 0
        private set
    var crop: Rect? = null
        private set

    override fun close() {
        closed++
    }

    override val cropRect: Rect get() = crop ?: Rect(0, 0, WIDTH, HEIGHT)

    override fun setCropRect(rect: Rect?) {
        crop = rect
    }

    override val format: Int = 0

    override val height: Int = HEIGHT

    override val width: Int = WIDTH

    override fun getPlanes(): Array<ImageProxy.PlaneProxy> = emptyArray()

    override fun getImage(): Image? = null

    override fun getImageInfo(): ImageInfo =
        object : ImageInfo {
            override fun getTagBundle(): TagBundle = error("not used")

            override fun getTimestamp(): Long = 0L

            override fun getRotationDegrees(): Int = rotation

            override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
        }

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
    }
}

/** Plays back recorded reads, one list per decoded frame; it can also fail like a broken native library. */
private class ScriptedDecoder(
    private val frames: MutableList<List<DecodedBarcode>>,
    private val failure: RuntimeException? = null,
) : BarcodeDecoder<ImageProxy> {
    var decoded = 0
        private set

    override fun decode(frame: ImageProxy): List<DecodedBarcode> {
        decoded++
        failure?.let { throw it }
        return if (frames.isEmpty()) emptyList() else frames.removeAt(0)
    }
}

@RunWith(RobolectricTestRunner::class)
class BarcodeAnalyzerTest {
    private val ean = DecodedBarcode("4006381333931", Symbology.EAN_13)
    private val outcomes = mutableListOf<ScanOutcome>()
    private val geometry = AtomicReference<ViewfinderGeometry?>(null)

    private fun analyzer(decoder: ScriptedDecoder) =
        BarcodeAnalyzer(
            processor = ScanFrameProcessor(decoder),
            geometry = geometry,
            onOutcome = { outcomes += it },
            postToMain = { it() },
            now = { 0L },
        )

    @Test
    fun aDisabledAnalyzerClosesTheFrameAndDoesNotDecode() {
        val decoder = ScriptedDecoder(mutableListOf(listOf(ean)))
        val image = FakeImage()

        analyzer(decoder).analyze(image)

        assertEquals(1, image.closed)
        assertEquals(0, decoder.decoded)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun aReadHandsOnOneOutcomeClosesTheFrameAndDisablesItself() {
        val decoder = ScriptedDecoder(mutableListOf(listOf(ean), listOf(ean)))
        val analyzer = analyzer(decoder).also { it.setEnabled(true) }
        val first = FakeImage()
        val second = FakeImage()

        analyzer.analyze(first)
        analyzer.analyze(second)

        val outcome = assertIs<ScanOutcome.Product>(outcomes.single())
        assertEquals("04006381333931", outcome.gtin14)
        assertEquals(1, first.closed)
        assertEquals(1, second.closed)
        assertEquals(1, decoder.decoded, "after an outcome nothing is decoded until the screen asks again")
    }

    @Test
    fun enablingAgainStartsANewRead() {
        val decoder = ScriptedDecoder(mutableListOf(listOf(ean), listOf(ean)))
        val analyzer = analyzer(decoder).also { it.setEnabled(true) }
        analyzer.analyze(FakeImage())

        analyzer.setEnabled(false)
        analyzer.setEnabled(true)
        analyzer.analyze(FakeImage())

        assertEquals(2, outcomes.size, "the processor was resumed, so the same pack can be read again")
    }

    @Test
    fun aFrameWithNoCodeIsClosedAndReportsNothing() {
        val decoder = ScriptedDecoder(mutableListOf(emptyList()))
        val analyzer = analyzer(decoder).also { it.setEnabled(true) }
        val image = FakeImage()

        analyzer.analyze(image)

        assertEquals(1, image.closed)
        assertEquals(1, decoder.decoded)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun aFailingDecoderStillClosesTheFrame() {
        val decoder = ScriptedDecoder(mutableListOf(), failure = IllegalStateException("native failure"))
        val analyzer = analyzer(decoder).also { it.setEnabled(true) }
        val image = FakeImage()

        assertFailsWith<IllegalStateException> { analyzer.analyze(image) }

        assertEquals(1, image.closed)
    }

    @Test
    fun theGuardTurnsAReaderFailureIntoNoCodesAndReportsOnlyTheClassName() {
        val reported = mutableListOf<String>()

        val codes = guardedDecode(reported::add) { throw IllegalStateException("4006381333931 could not be read") }

        assertTrue(codes.isEmpty())
        assertEquals(listOf("IllegalStateException"), reported)
    }

    @Test
    fun aGuardedDecoderNeverEndsTheAnalysisThread() {
        val failing = BarcodeDecoder<ImageProxy> { guardedDecode({}) { throw IllegalArgumentException("bad frame") } }
        val analyzer =
            BarcodeAnalyzer(ScanFrameProcessor(failing), geometry, { outcomes += it }, { it() }, now = { 0L })
                .also { it.setEnabled(true) }
        val image = FakeImage()

        analyzer.analyze(image)

        assertEquals(1, image.closed)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun theFrameIsCroppedToTheViewfinderBeforeDecoding() {
        geometry.set(ViewfinderGeometry(PixelRect(160, 90, 480, 270), viewWidth = 640, viewHeight = 360))
        val analyzer = analyzer(ScriptedDecoder(mutableListOf())).also { it.setEnabled(true) }
        val image = FakeImage()

        analyzer.analyze(image)

        assertEquals(Rect(256, 144, 1024, 576), image.crop)
    }

    @Test
    fun onlyACriticalErrorOrAnErrorAfterOpeningIsFatal() {
        fun state(error: Int?) =
            CameraState.create(
                CameraState.Type.OPENING,
                error?.let { CameraState.StateError.create(it) },
            )
        val recoverable = CameraState.ERROR_CAMERA_IN_USE
        val critical = CameraState.ERROR_CAMERA_DISABLED

        assertFalse(state(null).isFatal(wasOpen = true))
        assertFalse(state(recoverable).isFatal(wasOpen = false), "another app holds the camera for a moment")
        assertTrue(state(critical).isFatal(wasOpen = false))
        assertTrue(state(recoverable).isFatal(wasOpen = true))
    }
}

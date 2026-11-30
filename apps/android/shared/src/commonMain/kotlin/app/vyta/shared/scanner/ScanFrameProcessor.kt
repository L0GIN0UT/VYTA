package app.vyta.shared.scanner

import app.vyta.shared.barcode.BarcodeParser
import app.vyta.shared.barcode.BarcodeResult
import app.vyta.shared.barcode.InvalidReason
import app.vyta.shared.barcode.NotAProductReason
import app.vyta.shared.barcode.Symbology

/** The part of the image to read, in the frame's own pixels (the viewfinder; the rest is ignored). */
data class ScanRegion(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/**
 * One camera frame as the decoder needs it: the luminance plane only. Platform code fills it from its own image
 * type and releases that image right after the decoder returns; nothing here keeps a reference to platform types.
 */
class ScanFrame(
    val luma: ByteArray,
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val rotationDegrees: Int,
    val region: ScanRegion?,
    val timestampMillis: Long,
)

/**
 * A barcode as read by the decoder. [text] can be a marking code with a serial and a crypto key that identifies one
 * physical pack, so it exists only until [ScanFrameProcessor] has turned it into a GTIN; it is never printed.
 */
class DecodedBarcode(
    val text: String,
    val symbology: Symbology,
) {
    override fun toString(): String = "DecodedBarcode($symbology, ${text.length} chars)"
}

/** Reads barcodes from a frame; the platform provides the implementation (zxing-cpp on Android). */
fun interface BarcodeDecoder {
    /** All barcodes found in the frame; empty when there is none. Never throws for an unreadable frame. */
    fun decode(frame: ScanFrame): List<DecodedBarcode>
}

/** What a stopped scan hands over. Carries the GTIN only; the raw code is gone by then. */
sealed interface ScanOutcome {
    data class Product(
        val gtin14: String,
        /** The form printed on the pack (EAN-13, EAN-8, UPC-A). */
        val gtinDisplay: String,
    ) : ScanOutcome

    /** A valid code that is no catalog product ([reason]), or null for a link or service code. */
    data class NotAProduct(
        val reason: NotAProductReason?,
    ) : ScanOutcome
}

/**
 * Turns frames into at most one outcome: the first valid product code stops the analysis (a second read of the
 * same pack must not open a second sheet), a misread with a wrong check digit is ignored, and a code that is no
 * product at all (a link, a service code) is reported only when it is seen twice in a row, so one noisy frame does
 * not interrupt the user. Pure and single-threaded: the analyzer calls it from one executor.
 */
class ScanFrameProcessor(
    private val decoder: BarcodeDecoder,
) {
    private var pending: Sighting? = null

    var isStopped: Boolean = false
        private set

    /** Starts reading again after the user dismissed a result. */
    fun resume() {
        isStopped = false
        pending = null
    }

    fun process(frame: ScanFrame): ScanOutcome? {
        if (isStopped) return null
        val results = decoder.decode(frame).map { it to BarcodeParser.parse(it.text, it.symbology) }
        val outcome = firstProduct(results) ?: firstNotAProduct(results) ?: confirmedJunk(results, frame.timestampMillis)
        if (outcome != null) {
            isStopped = true
            pending = null
        }
        return outcome
    }

    private fun firstProduct(results: List<Pair<DecodedBarcode, BarcodeResult>>): ScanOutcome? =
        results.firstNotNullOfOrNull { (_, result) ->
            (result as? BarcodeResult.Product)?.let { ScanOutcome.Product(it.gtin14, it.gtinDisplay) }
        }

    private fun firstNotAProduct(results: List<Pair<DecodedBarcode, BarcodeResult>>): ScanOutcome? =
        results.firstNotNullOfOrNull { (_, result) ->
            (result as? BarcodeResult.NotAProduct)?.let { ScanOutcome.NotAProduct(it.reason) }
        }

    private fun confirmedJunk(results: List<Pair<DecodedBarcode, BarcodeResult>>, now: Long): ScanOutcome? {
        // A retail code with a wrong check digit or length is a misread, not a foreign code: ignored.
        val junk = results.firstOrNull { (_, result) -> result.isForeignCode() }?.first
        val previous = pending
        if (junk == null) {
            if (previous != null && now - previous.at > JUNK_WINDOW_MILLIS) pending = null
            return null
        }
        // The fingerprint stays in memory only for the next frame; it is a hash, not the text.
        val fingerprint = junk.text.hashCode()
        val repeated = previous != null && previous.fingerprint == fingerprint && now - previous.at <= JUNK_WINDOW_MILLIS
        pending = Sighting(fingerprint, now)
        return if (repeated) ScanOutcome.NotAProduct(null) else null
    }

    private fun BarcodeResult.isForeignCode(): Boolean =
        this is BarcodeResult.Invalid && (reason == InvalidReason.NO_GTIN || reason == InvalidReason.MALFORMED_GS1)

    private class Sighting(
        val fingerprint: Int,
        val at: Long,
    )

    companion object {
        /** Two sightings of the same foreign code this close together are a real read, not noise. */
        const val JUNK_WINDOW_MILLIS = 1_500L
    }
}

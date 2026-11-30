package app.vyta.ui.scanner

import android.util.Log
import androidx.camera.core.ImageProxy
import app.vyta.shared.barcode.Symbology
import app.vyta.shared.scanner.BarcodeDecoder
import app.vyta.shared.scanner.DecodedBarcode
import zxingcpp.BarcodeReader
import zxingcpp.BarcodeReader.Format

/**
 * zxing-cpp reading the luminance plane of a CameraX frame, offline. Only the formats a product pack carries are
 * enabled (EAN-13/8, UPC-A/E, DataMatrix for «Честный знак», Code 128 for GS1-128, QR for GS1 QR): fewer formats
 * means faster frames and fewer false reads. The image's crop rect (the viewfinder) and rotation are applied by the
 * reader itself.
 */
class ZxingBarcodeDecoder : BarcodeDecoder<ImageProxy> {
    private val reader =
        BarcodeReader(
            BarcodeReader.Options(
                formats = SUPPORTED_FORMATS,
                tryRotate = true,
                tryInvert = true,
                tryDownscale = true,
                maxNumberOfSymbols = MAX_SYMBOLS,
                // Plain: the data as encoded (GS1 separators as GS), not the human-readable "(01)..." form.
                textMode = BarcodeReader.TextMode.PLAIN,
            ),
        )

    override fun decode(frame: ImageProxy): List<DecodedBarcode> =
        guardedDecode(::logDecodeFailure) {
            reader.read(frame).mapNotNull { result ->
                result.text?.let { DecodedBarcode(it, result.format.toSymbology()) }
            }
        }

    private fun Format.toSymbology(): Symbology =
        when (this) {
            Format.EAN_13 -> Symbology.EAN_13
            Format.EAN_8 -> Symbology.EAN_8
            Format.UPC_A -> Symbology.UPC_A
            Format.UPC_E -> Symbology.UPC_E
            Format.DATA_MATRIX -> Symbology.DATA_MATRIX
            Format.CODE_128 -> Symbology.CODE_128
            Format.QR_CODE -> Symbology.QR_CODE
            else -> Symbology.OTHER
        }

    private fun logDecodeFailure(errorClass: String) {
        Log.w(TAG, "decode failed: $errorClass")
    }

    private companion object {
        const val TAG = "ZxingBarcodeDecoder"
        val SUPPORTED_FORMATS =
            setOf(
                Format.EAN_13,
                Format.EAN_8,
                Format.UPC_A,
                Format.UPC_E,
                Format.DATA_MATRIX,
                Format.CODE_128,
                Format.QR_CODE,
            )

        /** A pack seldom shows more than a retail code and a marking code. */
        const val MAX_SYMBOLS = 4
    }
}

/**
 * Runs a decode and returns nothing when the native reader fails (it signals a bad frame or a broken state with an
 * unchecked exception): an exception on the analysis thread would end the app, and the next frame is a fresh chance.
 * Only the class name of the failure is reported; the message could carry what was read.
 */
internal inline fun guardedDecode(report: (String) -> Unit, decode: () -> List<DecodedBarcode>): List<DecodedBarcode> =
    try {
        decode()
    } catch (e: IllegalStateException) {
        report(e::class.java.simpleName)
        emptyList()
    } catch (e: IllegalArgumentException) {
        report(e::class.java.simpleName)
        emptyList()
    } catch (e: UnsatisfiedLinkError) {
        report(e::class.java.simpleName)
        emptyList()
    }

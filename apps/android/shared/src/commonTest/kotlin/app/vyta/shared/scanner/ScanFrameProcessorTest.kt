package app.vyta.shared.scanner

import app.vyta.shared.barcode.NotAProductReason
import app.vyta.shared.barcode.Symbology
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A decoder that plays back recorded outputs, one list per frame; counts the frames it was asked to read. */
private class RecordedDecoder(
    private val frames: List<List<DecodedBarcode>>,
) : BarcodeDecoder<Unit> {
    var calls = 0
        private set

    override fun decode(frame: Unit): List<DecodedBarcode> = frames.getOrElse(calls++) { emptyList() }
}

class ScanFrameProcessorTest {
    private val gs = '\u001D'
    private val ean13 = DecodedBarcode("4006381333931", Symbology.EAN_13)

    // A Chestny ZNAK style marking: GTIN, serial and the crypto key / tail that must never leave the processor.
    private val marking =
        DecodedBarcode(
            "0104006381333931" + "21SERIAL123456" + gs + "91EE06" + gs + "92cryptotailcryptotail",
            Symbology.DATA_MATRIX,
        )

    private fun processor(vararg perFrame: List<DecodedBarcode>) =
        ScanFrameProcessor(RecordedDecoder(perFrame.toList()))

    @Test
    fun emptyFramesProduceNothing() {
        val p = processor(emptyList(), emptyList())
        assertNull(p.process(Unit, 0))
        assertNull(p.process(Unit, 100))
    }

    @Test
    fun firstValidRetailReadIsAProduct() {
        val outcome = processor(listOf(ean13)).process(Unit, 0)
        val product = assertIs<ScanOutcome.Product>(outcome)
        assertEquals("04006381333931", product.gtin14)
        assertEquals("4006381333931", product.gtinDisplay)
    }

    @Test
    fun markingCodeIsReducedToItsGtin() {
        val product = assertIs<ScanOutcome.Product>(processor(listOf(marking)).process(Unit, 0))
        assertEquals("04006381333931", product.gtin14)
        // Nothing of the serial or the crypto parts is left in the outcome or its text form.
        val text = product.toString()
        assertFalse("SERIAL" in text || "crypto" in text || "EE06" in text, text)
    }

    @Test
    fun aHumanReadableFormIsReducedToTheGtinToo() {
        // The same marking as the decoder prints it with the "(AI)" text mode, serial with a bracket in it.
        val hri = DecodedBarcode("(01)04006381333931(21)SE(RIAL)12(91)EE06(92)cryptotail", Symbology.DATA_MATRIX)
        val product = assertIs<ScanOutcome.Product>(processor(listOf(hri)).process(Unit, 0))
        assertEquals("04006381333931", product.gtin14)
        assertFalse("RIAL" in product.toString())
    }

    @Test
    fun aMarkingWithABracketInTheSerialInTheRawFormStillGivesTheGtin() {
        val raw =
            DecodedBarcode("0104006381333931" + "21SE(RIAL" + gs + "91EE06" + gs + "92tail", Symbology.DATA_MATRIX)
        val product = assertIs<ScanOutcome.Product>(processor(listOf(raw)).process(Unit, 0))
        assertEquals("04006381333931", product.gtin14)
    }

    @Test
    fun decodedBarcodeNeverPrintsItsText() {
        assertFalse("4006381333931" in ean13.toString())
        assertFalse("SERIAL" in marking.toString())
    }

    @Test
    fun analysisStopsAfterTheFirstValidRead() {
        val decoder = RecordedDecoder(listOf(listOf(ean13), listOf(ean13)))
        val p = ScanFrameProcessor(decoder)
        assertIs<ScanOutcome.Product>(p.process(Unit, 0))
        assertTrue(p.isStopped)
        assertNull(p.process(Unit, 50))
        assertEquals(1, decoder.calls, "a stopped processor must not even decode")
    }

    @Test
    fun resumeStartsReadingAgain() {
        val p = processor(listOf(ean13), listOf(ean13))
        p.process(Unit, 0)
        p.resume()
        assertFalse(p.isStopped)
        assertIs<ScanOutcome.Product>(p.process(Unit, 100))
    }

    @Test
    fun aMisreadWithABadCheckDigitIsIgnored() {
        val misread = DecodedBarcode("4006381333932", Symbology.EAN_13)
        val p = processor(listOf(misread), listOf(misread), listOf(ean13))
        assertNull(p.process(Unit, 0))
        assertNull(p.process(Unit, 100))
        assertIs<ScanOutcome.Product>(p.process(Unit, 200))
    }

    @Test
    fun aProductBesideNoiseWins() {
        val noise = DecodedBarcode("4006381333932", Symbology.EAN_13)
        assertIs<ScanOutcome.Product>(processor(listOf(noise, ean13)).process(Unit, 0))
    }

    @Test
    fun aCouponCodeIsReportedAsNotAProductAtOnce() {
        // EAN-13 with prefix 98 (refund receipts): valid check digit, not a catalog product.
        val coupon = DecodedBarcode(withCheck("981234567890"), Symbology.EAN_13)
        val outcome = assertIs<ScanOutcome.NotAProduct>(processor(listOf(coupon)).process(Unit, 0))
        assertEquals(NotAProductReason.COUPON, outcome.reason)
    }

    @Test
    fun aLinkInAQrCodeIsReportedOnlyWhenSeenTwiceInARow() {
        val link = DecodedBarcode("https://example.org/promo?id=42", Symbology.QR_CODE)
        val p = processor(listOf(link), listOf(link))
        assertNull(p.process(Unit, 0), "one sighting may be a misread")
        val outcome = assertIs<ScanOutcome.NotAProduct>(p.process(Unit, 300))
        assertNull(outcome.reason)
        assertTrue(p.isStopped)
    }

    @Test
    fun aDifferentLinkRestartsTheCount() {
        val a = DecodedBarcode("https://a.example/1", Symbology.QR_CODE)
        val b = DecodedBarcode("https://b.example/2", Symbology.QR_CODE)
        val p = processor(listOf(a), listOf(b), listOf(a))
        assertNull(p.process(Unit, 0))
        assertNull(p.process(Unit, 100))
        assertNull(p.process(Unit, 200))
    }

    @Test
    fun aLinkSeenAgainAfterTheWindowStartsOver() {
        val link = DecodedBarcode("https://example.org/x", Symbology.QR_CODE)
        val p = processor(listOf(link), listOf(link))
        assertNull(p.process(Unit, 0))
        assertNull(p.process(Unit, ScanFrameProcessor.JUNK_WINDOW_MILLIS + 1))
    }

    @Test
    fun aProductInTheNextFrameBeatsAPendingLink() {
        val link = DecodedBarcode("https://example.org/x", Symbology.QR_CODE)
        val p = processor(listOf(link), listOf(ean13))
        assertNull(p.process(Unit, 0))
        assertIs<ScanOutcome.Product>(p.process(Unit, 100))
    }

    private fun withCheck(body: String): String {
        var sum = 0
        for ((i, ch) in body.reversed().withIndex()) sum += (ch - '0') * if (i % 2 == 0) 3 else 1
        return body + ((10 - sum % 10) % 10)
    }
}

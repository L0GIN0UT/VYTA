package app.vyta.shared.barcode

import app.vyta.shared.barcode.BarcodeResult.Invalid
import app.vyta.shared.barcode.BarcodeResult.NotAProduct
import app.vyta.shared.barcode.BarcodeResult.Product
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BarcodeParserReviewTest {
    private val gs = '\u001D'

    private fun withCheck(body: String): String {
        var sum = 0
        for ((i, ch) in body.reversed().withIndex()) sum += (ch - '0') * if (i % 2 == 0) 3 else 1
        return body + ((10 - sum % 10) % 10)
    }

    private fun product(r: BarcodeResult): Product = assertIs<Product>(r)

    private val gtin = withCheck("460123456789")
    private val gtin14 = "0$gtin"
    private val serial13 = "5Zx9aB3kQ-mP2"
    private val key4 = "Ab3d"
    private val sig44 = "A".repeat(10) + "b".repeat(10) + "7".repeat(10) + "Z".repeat(10) + "q!#$"

    @Test
    fun e0RoutesByBodyLength() {
        assertEquals(BarcodeSource.UPCE, product(BarcodeParser.parse("]E004252614")).source)
        assertEquals("042100005264", product(BarcodeParser.parse("]E004252614")).gtinDisplay)
        assertEquals(BarcodeSource.UPCA, product(BarcodeParser.parse("]E0036000291452")).source)
        assertEquals(BarcodeSource.EAN13, product(BarcodeParser.parse("]E04006381333931")).source)
    }

    @Test
    fun e3TakesFirst13Digits() {
        assertEquals("4006381333931", product(BarcodeParser.parse("]E3400638133393112")).gtinDisplay)
        assertEquals("4006381333931", product(BarcodeParser.parse("]E340063813339311234")).gtinDisplay)
        assertEquals("4006381333931", product(BarcodeParser.parse("]E34006381333931")).gtinDisplay)
    }

    @Test
    fun rcn8IsInStore() {
        for (first in listOf('0', '2')) {
            val code = withCheck("${first}123456")
            assertEquals(
                NotAProductReason.IN_STORE,
                assertIs<NotAProduct>(BarcodeParser.parse(code, Symbology.EAN_8)).reason,
            )
        }
        assertIs<Product>(BarcodeParser.parse("96385074", Symbology.EAN_8))
    }

    @Test
    fun indicatorNineIsVariableMeasure() {
        val g = withCheck("9460123456789")
        assertEquals(
            NotAProductReason.VARIABLE_MEASURE,
            assertIs<NotAProduct>(BarcodeParser.parse(g)).reason,
        )
        assertEquals(
            NotAProductReason.VARIABLE_MEASURE,
            assertIs<NotAProduct>(BarcodeParser.parse("01${g}21A", Symbology.DATA_MATRIX)).reason,
        )
    }

    @Test
    fun splitSerialAndTailDirect() {
        val serial = "93aa93bbb9393"
        assertEquals(serial, Gs1ElementString.splitSerialAndTail("${serial}93$key4"))
        assertEquals(serial13, Gs1ElementString.splitSerialAndTail("${serial13}91${key4}92$sig44"))
        assertNull(Gs1ElementString.splitSerialAndTail("x".repeat(30)))
        assertNull(Gs1ElementString.splitSerialAndTail("93$key4"))
    }

    @Test
    fun realisticShortSerialsWithoutGs() {
        for (serial in listOf("aB3dE9", "aB3dE9z")) {
            val p = product(BarcodeParser.parse("01${gtin14}21${serial}93$key4", Symbology.DATA_MATRIX))
            assertEquals(gtin14, p.gtin14)
            assertTrue(p.hasSerial)
            assertTrue(p.hasCryptoKey)
        }
    }

    @Test
    fun tailHeuristicNotAppliedWhenChunkEndsAtRealGs() {
        val p = product(BarcodeParser.parse("01${gtin14}21ab93cdef${gs}17251231", Symbology.DATA_MATRIX))
        assertTrue(p.hasSerial)
        assertFalse(p.hasCryptoKey)
    }

    @Test
    fun newFixedLengthAis() {
        val raw = "4101234567890128" + "422643" + "7003" + "2512311200" + "8005" + "123456" + "01$gtin14"
        assertEquals(gtin14, product(BarcodeParser.parse(raw, Symbology.CODE_128)).gtin14)
    }

    @Test
    fun guessedGs1HasNeutralSource() {
        assertEquals(BarcodeSource.GS1_UNKNOWN, product(BarcodeParser.parse("01${gtin14}21AB${gs}10L")).source)
    }

    @Test
    fun guessedEightDigitsFallsBackToUpcE() {
        val p = product(BarcodeParser.parse("04252614"))
        assertEquals(BarcodeSource.UPCE, p.source)
        assertEquals("042100005264", p.gtinDisplay)
        assertEquals(BarcodeSource.EAN8, product(BarcodeParser.parse("96385074")).source)
    }

    @Test
    fun digitalLinkUri() {
        val p = product(BarcodeParser.parse("https://id.example.com/01/$gtin14/21/SER%2001"))
        assertEquals(gtin14, p.gtin14)
        assertEquals(gtin, p.gtinDisplay)
        assertTrue(p.hasSerial)
        assertFalse(p.hasCryptoKey)
        val q = product(BarcodeParser.parse("https://x.com/01/$gtin14?17=251231&93=$key4#f", Symbology.QR_CODE))
        assertEquals(BarcodeSource.GS1_QR, q.source)
        assertFalse(q.hasSerial)
        assertTrue(q.hasCryptoKey)
        assertEquals(Invalid(InvalidReason.NO_GTIN), BarcodeParser.parse("https://example.com/menu/42"))
    }

    @Test
    fun bracketedHri() {
        val p = product(BarcodeParser.parse("(01)$gtin14(21)AB12(93)$key4"))
        assertEquals(gtin14, p.gtin14)
        assertTrue(p.hasSerial)
        assertTrue(p.hasCryptoKey)
        assertEquals(Invalid(InvalidReason.NO_GTIN), BarcodeParser.parse("(10)LOT1"))
    }
}

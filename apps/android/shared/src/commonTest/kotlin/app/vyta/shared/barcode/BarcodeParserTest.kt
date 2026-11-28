package app.vyta.shared.barcode

import app.vyta.shared.barcode.BarcodeResult.Invalid
import app.vyta.shared.barcode.BarcodeResult.NotAProduct
import app.vyta.shared.barcode.BarcodeResult.Product
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BarcodeParserTest {
    private val gs = '\u001D'

    /** Appends a GS1 mod-10 check digit to [body]. */
    private fun withCheck(body: String): String {
        var sum = 0
        for ((i, ch) in body.reversed().withIndex()) sum += (ch - '0') * if (i % 2 == 0) 3 else 1
        return body + ((10 - sum % 10) % 10)
    }

    private fun product(r: BarcodeResult): Product = assertIs<Product>(r)

    // ---- retail symbologies ----

    @Test
    fun ean13Valid() {
        val p = product(BarcodeParser.parse("4006381333931", Symbology.EAN_13))
        assertEquals("04006381333931", p.gtin14)
        assertEquals("4006381333931", p.gtinDisplay)
        assertEquals(BarcodeSource.EAN13, p.source)
        assertNull(p.serial)
        assertFalse(p.hasCryptoKey)
    }

    @Test
    fun ean13BadCheckDigit() {
        assertEquals(Invalid(InvalidReason.BAD_CHECK_DIGIT), BarcodeParser.parse("4006381333932", Symbology.EAN_13))
    }

    @Test
    fun ean8Valid() {
        val p = product(BarcodeParser.parse("96385074", Symbology.EAN_8))
        assertEquals("00000096385074", p.gtin14)
        assertEquals("96385074", p.gtinDisplay)
        assertEquals(BarcodeSource.EAN8, p.source)
    }

    @Test
    fun ean8BadCheckDigit() {
        assertEquals(Invalid(InvalidReason.BAD_CHECK_DIGIT), BarcodeParser.parse("96385075", Symbology.EAN_8))
    }

    @Test
    fun upcAValid() {
        val p = product(BarcodeParser.parse("036000291452", Symbology.UPC_A))
        assertEquals("00036000291452", p.gtin14)
        assertEquals("036000291452", p.gtinDisplay)
        assertEquals(BarcodeSource.UPCA, p.source)
    }

    @Test
    fun upcABadCheckDigit() {
        assertEquals(Invalid(InvalidReason.BAD_CHECK_DIGIT), BarcodeParser.parse("036000291453", Symbology.UPC_A))
    }

    @Test
    fun upcEExpandsToUpcA() {
        val p = product(BarcodeParser.parse("04252614", Symbology.UPC_E))
        assertEquals("042100005264", p.gtinDisplay)
        assertEquals("00042100005264", p.gtin14)
        assertEquals(BarcodeSource.UPCE, p.source)
    }

    @Test
    fun upcEAllExpansionRules() {
        // Public GS1 examples, one per last-digit rule (number system 0, check digit computed).
        val cases =
            mapOf(
                "123450" to "1200000345",
                "123451" to "1210000345",
                "123452" to "1220000345",
                "123453" to "1230000045",
                "123454" to "1234000005",
                "123455" to "1234500005",
                "123459" to "1234500009",
            )
        for ((middle, upcA10) in cases) {
            val upcA = withCheck("0$upcA10")
            val upcE = "0$middle${upcA.last()}"
            val p = product(BarcodeParser.parse(upcE, Symbology.UPC_E))
            assertEquals(upcA, p.gtinDisplay, "UPC-E $upcE")
        }
    }

    @Test
    fun upcEBadCheckDigit() {
        assertEquals(Invalid(InvalidReason.BAD_CHECK_DIGIT), BarcodeParser.parse("04252615", Symbology.UPC_E))
    }

    @Test
    fun upcEBadNumberSystem() {
        assertIs<Invalid>(BarcodeParser.parse("24252614", Symbology.UPC_E))
    }

    @Test
    fun wrongLengthForSymbology() {
        assertEquals(Invalid(InvalidReason.BAD_LENGTH), BarcodeParser.parse("4006381333", Symbology.EAN_13))
    }

    @Test
    fun nonNumericRetail() {
        assertEquals(Invalid(InvalidReason.NOT_NUMERIC), BarcodeParser.parse("40063813339A1", Symbology.EAN_13))
    }

    @Test
    fun formatGuessedFromLengthWhenUnknown() {
        assertEquals(BarcodeSource.EAN13, product(BarcodeParser.parse("4006381333931")).source)
        assertEquals(BarcodeSource.EAN8, product(BarcodeParser.parse("96385074")).source)
        assertEquals(BarcodeSource.UPCA, product(BarcodeParser.parse("036000291452")).source)
    }

    @Test
    fun gtin14Normalization() {
        val gtin = withCheck("1400638133393")
        val p = product(BarcodeParser.parse(gtin))
        assertEquals(gtin, p.gtin14)
        assertEquals(gtin, p.gtinDisplay)
        assertEquals(BarcodeSource.GTIN14, p.source)
        val leadingZero = withCheck("0400638133393")
        assertEquals("4006381333931", product(BarcodeParser.parse(leadingZero)).gtinDisplay)
    }

    @Test
    fun surroundingNewlinesIgnored() {
        assertEquals("04006381333931", product(BarcodeParser.parse("4006381333931\r\n", Symbology.EAN_13)).gtin14)
    }

    @Test
    fun eanSymbologyIdentifier() {
        assertEquals("04006381333931", product(BarcodeParser.parse("]E04006381333931")).gtin14)
        assertEquals("00000096385074", product(BarcodeParser.parse("]E496385074")).gtin14)
    }

    // ---- not a product ----

    @Test
    fun inStorePrefixes() {
        for (prefix in listOf("02", "04", "20", "25", "29")) {
            val code = withCheck(prefix + "1234567890")
            val r = BarcodeParser.parse(code, Symbology.EAN_13)
            assertEquals(NotAProduct(NotAProductReason.IN_STORE, "0$code"), r, prefix)
        }
    }

    @Test
    fun upcAVariableWeightIsInStore() {
        val code = withCheck("2" + "1234567890")
        assertEquals(
            NotAProductReason.IN_STORE,
            assertIs<NotAProduct>(BarcodeParser.parse(code, Symbology.UPC_A)).reason,
        )
    }

    @Test
    fun couponPrefixes() {
        for (prefix in listOf("98", "99", "05")) {
            val code = withCheck(prefix + "1234567890")
            assertEquals(
                NotAProductReason.COUPON,
                assertIs<NotAProduct>(BarcodeParser.parse(code, Symbology.EAN_13)).reason,
            )
        }
    }

    @Test
    fun isbnIsBook() {
        val r = assertIs<NotAProduct>(BarcodeParser.parse("9780306406157", Symbology.EAN_13))
        assertEquals(NotAProductReason.BOOK, r.reason)
        val r2 = assertIs<NotAProduct>(BarcodeParser.parse(withCheck("979123456789"), Symbology.EAN_13))
        assertEquals(NotAProductReason.BOOK, r2.reason)
    }

    @Test
    fun russianAndNormalPrefixesAreProducts() {
        for (prefix in listOf("460", "461", "469", "482", "400", "590")) {
            assertIs<Product>(BarcodeParser.parse(withCheck(prefix + "123456789"), Symbology.EAN_13), prefix)
        }
    }

    // ---- GS1 DataMatrix / GS1-128 ----

    private val gtin = withCheck("460123456789") // 13 digits, Russian prefix
    private val gtin14 = "0$gtin"

    @Test
    fun dataMatrixWithGs() {
        val raw = "01${gtin14}21ABC123xyz${gs}17251231"
        val p = product(BarcodeParser.parse(raw, Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertEquals(gtin, p.gtinDisplay)
        assertEquals("ABC123xyz", p.serial)
        assertEquals(BarcodeSource.GS1_DATAMATRIX, p.source)
        assertFalse(p.hasCryptoKey)
    }

    @Test
    fun dataMatrixGtinOnly() {
        val p = product(BarcodeParser.parse("01$gtin14", Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertNull(p.serial)
    }

    @Test
    fun dataMatrixWithSymbologyIdentifiers() {
        val raw = "]d201${gtin14}21SER001"
        val p = product(BarcodeParser.parse(raw))
        assertEquals(gtin14, p.gtin14)
        assertEquals(BarcodeSource.GS1_DATAMATRIX, p.source)
        assertEquals("SER001", p.serial)
        val c1 = product(BarcodeParser.parse("]C101${gtin14}10LOT1${gs}21S2"))
        assertEquals(BarcodeSource.GS1_128, c1.source)
        assertEquals("S2", c1.serial)
        val q3 = product(BarcodeParser.parse("]Q301${gtin14}21S3"))
        assertEquals(BarcodeSource.GS1_QR, q3.source)
    }

    @Test
    fun leadingFnc1AsGsIsDropped() {
        val p = product(BarcodeParser.parse("${gs}01${gtin14}21AB$gs", Symbology.DATA_MATRIX))
        assertEquals("AB", p.serial)
    }

    @Test
    fun gs1128WithDatesAndLotWithoutGs() {
        val p = product(BarcodeParser.parse("01${gtin14}17251231", Symbology.CODE_128))
        assertEquals(gtin14, p.gtin14)
        assertEquals(BarcodeSource.GS1_128, p.source)
        val q = product(BarcodeParser.parse("01${gtin14}15251231${gs}10LOT7", Symbology.CODE_128))
        assertEquals(gtin14, q.gtin14)
    }

    @Test
    fun gs1BadCheckDigit() {
        val bad = "0" + gtin.dropLast(1) + ((gtin.last() - '0' + 1) % 10)
        assertEquals(Invalid(InvalidReason.BAD_CHECK_DIGIT), BarcodeParser.parse("01${bad}21X", Symbology.DATA_MATRIX))
    }

    @Test
    fun gs1WithoutGtin() {
        assertEquals(Invalid(InvalidReason.NO_GTIN), BarcodeParser.parse("10LOT123", Symbology.DATA_MATRIX))
        assertEquals(Invalid(InvalidReason.NO_GTIN), BarcodeParser.parse("hello world"))
    }

    @Test
    fun gs1InStoreGtinIsNotAProduct() {
        val g = "0" + withCheck("201234567890")
        assertIs<NotAProduct>(BarcodeParser.parse("01${g}21A", Symbology.DATA_MATRIX))
    }

    @Test
    fun gs1WithIndicatorDigit() {
        val g = withCheck("1460123456789")
        val p = product(BarcodeParser.parse("01$g", Symbology.DATA_MATRIX))
        assertEquals(g, p.gtinDisplay)
    }

    // ---- Chestny Znak style (synthetic) ----

    private val serial13 = "5Zx9aB3kQ-mP2" // synthetic, 13 chars
    private val key4 = "Ab3d"
    private val sig44 = "A".repeat(10) + "b".repeat(10) + "7".repeat(10) + "Z".repeat(10) + "q!#$"

    @Test
    fun chestnyZnakShortTailWithGs() {
        val p = product(BarcodeParser.parse("01${gtin14}21$serial13${gs}93$key4", Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertEquals(serial13, p.serial)
        assertTrue(p.hasCryptoKey)
    }

    @Test
    fun chestnyZnakShortTailWithoutGs() {
        val p = product(BarcodeParser.parse("01${gtin14}21${serial13}93$key4", Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertEquals(serial13, p.serial)
        assertTrue(p.hasCryptoKey)
    }

    @Test
    fun chestnyZnakShortTailSerialContaining93() {
        val serial = "93aa93bbb9393" // contains "93" in several places
        val p = product(BarcodeParser.parse("01${gtin14}21${serial}93$key4", Symbology.DATA_MATRIX))
        assertEquals(serial, p.serial)
    }

    @Test
    fun chestnyZnakFullTailWithGs() {
        val raw = "01${gtin14}21$serial13${gs}91$key4${gs}92$sig44"
        val p = product(BarcodeParser.parse(raw, Symbology.DATA_MATRIX))
        assertEquals(serial13, p.serial)
        assertTrue(p.hasCryptoKey)
    }

    @Test
    fun chestnyZnakFullTailWithoutGs() {
        val raw = "01${gtin14}21${serial13}91${key4}92$sig44"
        val p = product(BarcodeParser.parse(raw, Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertEquals(serial13, p.serial)
        assertTrue(p.hasCryptoKey)
    }

    @Test
    fun chestnyZnakKeyWithoutGsBeforeSignature() {
        val raw = "01${gtin14}21$serial13${gs}91${key4}92$sig44"
        val p = product(BarcodeParser.parse(raw, Symbology.DATA_MATRIX))
        assertEquals(serial13, p.serial)
        assertTrue(p.hasCryptoKey)
    }

    @Test
    fun ambiguousSerialStillReturnsGtin() {
        // Serial too long to bound and no known tail: GTIN must still come back.
        val raw = "01${gtin14}21" + "x".repeat(40)
        val p = product(BarcodeParser.parse(raw, Symbology.DATA_MATRIX))
        assertEquals(gtin14, p.gtin14)
        assertNull(p.serial)
    }

    @Test
    fun cryptoValuesAreNeverExposed() {
        val p = product(BarcodeParser.parse("01${gtin14}21${serial13}93$key4", Symbology.DATA_MATRIX))
        assertFalse(p.toString().contains(key4))
        assertFalse(p.toString().contains(serial13))
    }

    // ---- rejection and robustness ----

    @Test
    fun emptyAndTooLong() {
        assertEquals(Invalid(InvalidReason.EMPTY), BarcodeParser.parse(""))
        assertEquals(Invalid(InvalidReason.EMPTY), BarcodeParser.parse("\r\n"))
        assertEquals(Invalid(InvalidReason.TOO_LONG), BarcodeParser.parse("1".repeat(513)))
    }

    @Test
    fun maxLengthIsAccepted() {
        assertIs<Invalid>(BarcodeParser.parse("1".repeat(512), Symbology.DATA_MATRIX))
    }

    @Test
    fun nonPrintableRejected() {
        assertEquals(Invalid(InvalidReason.ILLEGAL_CHARACTER), BarcodeParser.parse("0123\u0000456"))
        assertEquals(Invalid(InvalidReason.ILLEGAL_CHARACTER), BarcodeParser.parse("01\u001E23"))
        assertEquals(Invalid(InvalidReason.ILLEGAL_CHARACTER), BarcodeParser.parse("0123é"))
        assertEquals(Invalid(InvalidReason.ILLEGAL_CHARACTER), BarcodeParser.parse("12 34\t"))
    }

    @Test
    fun randomInputNeverThrows() {
        val random = Random(42)
        val alphabet = "0123456789]01 \u001D()ABCdE?\u0000ÿ-"
        val formats = Symbology.entries + listOf(null)
        repeat(20_000) {
            val len = random.nextInt(0, 80)
            val s = buildString { repeat(len) { append(alphabet[random.nextInt(alphabet.length)]) } }
            BarcodeParser.parse(s, formats[random.nextInt(formats.size)])
        }
    }

    @Test
    fun randomGs1LikeInputNeverThrows() {
        val random = Random(7)
        val fragments =
            listOf("01", "21", "91", "92", "93", "10", "17", "310", "3103", gtin14, "$gs", "AB", "123456", "]d2")
        repeat(20_000) {
            val s = buildString { repeat(random.nextInt(0, 12)) { append(fragments[random.nextInt(fragments.size)]) } }
            BarcodeParser.parse(s, Symbology.DATA_MATRIX)
            BarcodeParser.parse(s)
        }
    }
}

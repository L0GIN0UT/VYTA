package app.vyta.shared.scanner

import app.vyta.shared.barcode.NotAProductReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ManualCodeTest {
    private fun withCheck(body: String): String {
        var sum = 0
        for ((i, ch) in body.reversed().withIndex()) sum += (ch - '0') * if (i % 2 == 0) 3 else 1
        return body + ((10 - sum % 10) % 10)
    }

    @Test
    fun sanitizeKeepsDigitsAndCapsTheLength() {
        assertEquals("4006381333931", ManualCode.sanitize("4006 3813-33931"))
        assertEquals("40063813339310", ManualCode.sanitize("400638133393101234"))
        assertEquals("", ManualCode.sanitize("abc"))
    }

    @Test
    fun anEmptyFieldIsNotAnError() {
        assertEquals(ManualCodeCheck.Empty, ManualCode.check(""))
    }

    @Test
    fun eightTwelveThirteenAndFourteenDigitsAreAccepted() {
        listOf("96385074", "036000291452", "4006381333931", "04006381333931").forEach { code ->
            val valid = assertIs<ManualCodeCheck.Valid>(ManualCode.check(code), code)
            val product = assertIs<ScanOutcome.Product>(valid.outcome)
            assertEquals(code.padStart(14, '0'), product.gtin14)
        }
    }

    @Test
    fun otherLengthsAreRejected() {
        listOf("4", "4607098", "460709876", "46070987654").forEach { code ->
            assertEquals(ManualCodeCheck.BadLength, ManualCode.check(code), code)
        }
    }

    @Test
    fun aWrongCheckDigitIsATypo() {
        assertEquals(ManualCodeCheck.BadChecksum, ManualCode.check("4006381333932"))
        assertEquals(ManualCodeCheck.BadChecksum, ManualCode.check("96385075"))
    }

    @Test
    fun aValidCouponCodeIsReportedAsNotAProduct() {
        val valid = assertIs<ManualCodeCheck.Valid>(ManualCode.check(withCheck("981234567890")))
        assertEquals(ScanOutcome.NotAProduct(NotAProductReason.COUPON), valid.outcome)
    }
}

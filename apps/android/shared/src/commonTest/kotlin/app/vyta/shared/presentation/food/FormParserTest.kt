package app.vyta.shared.presentation.food

import app.vyta.shared.common.DomainError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FormParserTest {
    @Test
    fun decimalsAcceptACommaADotAndATrailingSeparator() {
        assertEquals(11.5, parseDecimal("11,5"))
        assertEquals(11.5, parseDecimal("11.5"))
        assertEquals(5.0, parseDecimal("5,"))
        assertEquals(5.0, parseDecimal("5."))
        assertEquals(0.5, parseDecimal(".5"))
        assertEquals(1200.0, parseDecimal("1 200"))
    }

    @Test
    fun decimalsRejectSignsLettersAndSeveralSeparators() {
        listOf("-1", "+1", "abc", "1,2,3", "1e3", ",", "", " ").forEach { assertNull(parseDecimal(it), it) }
    }

    @Test
    fun textWithForbiddenCharactersOrTooManyCodePointsIsRejected() {
        assertEquals(FieldError.REQUIRED, FormParser.textError("  ", required = true))
        assertNull(FormParser.textError("  ", required = false))
        assertEquals(FieldError.INVALID_TEXT, FormParser.textError("хлеб\u0007", required = true))
        assertEquals(FieldError.INVALID_TEXT, FormParser.textError("хлеб\n", required = true))
        assertEquals(FieldError.TOO_LONG, FormParser.textError("я".repeat(201), required = true))
        assertNull(FormParser.textError("я".repeat(200), required = true))
    }

    @Test
    fun anEmojiCountsAsOneCharacterLikeOnTheServer() {
        // 200 emoji are 400 UTF-16 units but 200 code points: allowed.
        assertNull(FormParser.textError("🍞".repeat(200), required = true))
        assertEquals(FieldError.TOO_LONG, FormParser.textError("🍞".repeat(201), required = true))
    }

    @Test
    fun takeCodePointsNeverCutsASurrogatePair() {
        val bread = "🍞"

        assertEquals(bread + bread, (bread + bread + bread).takeCodePoints(2))
        assertEquals("ab", "abc".takeCodePoints(2))
        assertEquals("abc", "abc".takeCodePoints(5))
    }

    @Test
    fun theSuggestedKcalIsCappedAtThePhysicalLimit() {
        assertEquals(902, suggestedKcal(904.5))
        assertEquals(335, suggestedKcal(335.2))
    }

    @Test
    fun lineBreaksBecomeASingleSpace() {
        assertEquals("a b c", "a\nb\r\n c".withoutLineBreaks())
        assertEquals("a  b", "a  b".withoutLineBreaks())
    }

    @Test
    fun aDomainRejectionNamesTheFieldWhenItCan() {
        assertEquals(
            mapOf(ManualFoodField.NAME to FieldError.INVALID_TEXT),
            DomainError.Invalid("name").toSaveFailure().errors,
        )
        assertEquals(
            mapOf(ManualFoodField.BRAND to FieldError.INVALID_TEXT),
            DomainError.Invalid("brand").toSaveFailure().errors,
        )
        assertEquals(
            mapOf(ManualFoodField.KCAL to FieldError.KCAL_TOO_HIGH),
            DomainError.Invalid("kcal").toSaveFailure().errors,
        )
        assertEquals(
            mapOf(ManualFoodField.SUGAR to FieldError.SUGAR_ABOVE_CARBS),
            DomainError.Invalid("sugar").toSaveFailure().errors,
        )
    }

    @Test
    fun theMacrosRuleIsAFormLevelProblemWithItsOwnMessage() {
        assertEquals(FormError.MACROS_EXCEED_WEIGHT, DomainError.Invalid("macros").toSaveFailure().formError)
    }

    @Test
    fun anythingElseIsAFormLevelFailure() {
        listOf(DomainError.Invalid("units"), DomainError.SyncPending, DomainError.NotFound("food", "x"))
            .forEach {
                val failure = it.toSaveFailure()
                assertEquals(emptyMap(), failure.errors, "$it")
                assertEquals(FormError.SAVE_FAILED, failure.formError, "$it")
            }
    }
}

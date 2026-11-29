package app.vyta.shared.presentation.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PasswordFormRulesTest {
    private val good = "Kestrel-2027-lake"

    @Test
    fun maskedEmailKeepsOnlyTheFirstLetterAndTheDomain() {
        assertEquals("a***@mail.ru", MaskedEmail.of("anna@mail.ru"))
        assertEquals("d***@example.com", MaskedEmail.of("demo@example.com"))
        assertEquals("not-an-email", MaskedEmail.of("not-an-email"))
    }

    @Test
    fun aShortPasswordReportsHowManyCharactersAreMissing() {
        assertEquals(NewPasswordIssue.TooShort(4, 6), PasswordFormRules.newPasswordIssue("old", "abcd"))
        assertNull(PasswordFormRules.newPasswordIssue("old", ""))
        assertNull(PasswordFormRules.newPasswordIssue("old", "abcdefghij"))
    }

    @Test
    fun aTooLongOrUnchangedPasswordIsAnIssue() {
        assertEquals(NewPasswordIssue.TooLong, PasswordFormRules.newPasswordIssue("old", "x".repeat(129)))
        assertEquals(NewPasswordIssue.SameAsCurrent, PasswordFormRules.newPasswordIssue(good, good))
        assertNull(PasswordFormRules.newPasswordIssue(null, good))
    }

    @Test
    fun repeatMismatchOnlyCountsOnceTheNewPasswordIsValid() {
        assertFalse(PasswordFormRules.repeatMismatch("short", "other"))
        assertFalse(PasswordFormRules.repeatMismatch(good, ""))
        assertTrue(PasswordFormRules.repeatMismatch(good, "$good!"))
        assertFalse(PasswordFormRules.repeatMismatch(good, good))
    }

    @Test
    fun theBlockerNamesTheFirstThingMissing() {
        fun b(
            current: String?,
            new: String,
            repeat: String,
            wrong: Boolean = false,
        ) = PasswordFormRules.blocker(current, new, repeat, wrong)
        assertEquals(SubmitBlocker.ENTER_CURRENT_AND_NEW, b("", "", ""))
        assertEquals(SubmitBlocker.ENTER_CURRENT, b("", good, good))
        assertEquals(SubmitBlocker.ENTER_NEW, b("old", "", ""))
        assertEquals(SubmitBlocker.ENTER_NEW, b(null, "", ""))
        assertEquals(SubmitBlocker.NEW_TOO_SHORT, b("old", "abc", "abc"))
        assertEquals(SubmitBlocker.SAME_AS_CURRENT, b(good, good, good))
        assertEquals(SubmitBlocker.REPEAT_NEW, b("old", good, ""))
        assertEquals(SubmitBlocker.REPEAT_MISMATCH, b("old", good, "nope"))
        assertEquals(SubmitBlocker.FIX_CURRENT, b("old", good, good, wrong = true))
        assertNull(b("old", good, good))
        assertNull(b(null, good, good))
    }
}

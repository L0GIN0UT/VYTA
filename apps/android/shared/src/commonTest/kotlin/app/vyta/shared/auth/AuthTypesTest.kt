package app.vyta.shared.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthTypesTest {
    private val json = AuthJson

    @Test
    fun sessionDecodesContractExample() {
        val dto =
            json.decodeFromString<SessionDto>(
                """{"access_token":"a","refresh_token":"r","token_type":"bearer","expires_in":900,
                    "user":{"id":"uuid","email":"a@b.ru","role":"user"}}""",
            )
        assertEquals(SessionDto("a", "r", "bearer", 900, User("uuid", "a@b.ru", "user")), dto)
        assertEquals(dto, json.decodeFromString<SessionDto>(json.encodeToString(dto)))
    }

    @Test
    fun requestsEncodeSnakeCase() {
        assertEquals(
            """{"invite_code":"C","email":"e"}""",
            json.encodeToString(RegisterStartRequest("C", "e")),
        )
        assertEquals("""{"email":"e","code":"123456"}""", json.encodeToString(VerifyCodeRequest("e", "123456")))
        assertEquals(
            """{"registration_token":"t","password":"p"}""",
            json.encodeToString(RegisterCompleteRequest("t", "p")),
        )
        assertEquals("""{"email":"e"}""", json.encodeToString(ForgotPasswordRequest("e")))
        assertEquals(
            """{"reset_token":"t","new_password":"p"}""",
            json.encodeToString(ResetPasswordRequest("t", "p")),
        )
        assertEquals("""{"email":"e","password":"p"}""", json.encodeToString(LoginRequest("e", "p")))
        assertEquals("""{"refresh_token":"r"}""", json.encodeToString(RefreshRequest("r")))
        assertEquals("""{"refresh_token":"r"}""", json.encodeToString(LogoutRequest("r")))
    }

    @Test
    fun meDecodes() {
        val me =
            json.decodeFromString<MeResponse>(
                """{"id":"i","email":"e","role":"admin","created_at":"2026-01-01T00:00:00Z"}""",
            )
        assertEquals("2026-01-01T00:00:00Z", me.createdAt)
    }

    @Test
    fun problemDetailsDecodesCode() {
        val p =
            json.decodeFromString<ProblemDetails>(
                """{"type":"about:blank","title":"t","status":401,"detail":"d","code":"token_invalid","extra":1}""",
            )
        assertEquals("token_invalid", p.code)
        assertEquals(401, p.status)
    }

    @Test
    fun createInviteRequestOmitsNullNoteAndDefaultsTo7Days() {
        assertEquals("""{"expires_in_days":7}""", json.encodeToString(CreateInviteRequest()))
        assertEquals("""{"expires_in_days":3,"note":"n"}""", json.encodeToString(CreateInviteRequest(3, "n")))
    }

    @Test
    fun inviteListDecodesContractExample() {
        val list =
            json.decodeFromString<InviteList>(
                """{"items":[{"id":"1","note":null,"created_at":"c","expires_at":"e","status":"used","used_by_email":"x@y.ru"},
                    {"id":"2","created_at":"c","expires_at":"e","status":"active"}],"next_cursor":null}""",
            )
        assertEquals(2, list.items.size)
        assertEquals("x@y.ru", list.items[0].usedByEmail)
        assertNull(list.items[1].usedByEmail)
        assertNull(list.nextCursor)
        val created =
            json.decodeFromString<CreatedInvite>(
                """{"id":"1","code":"ABCD-EFGH-JKMN","expires_at":"e","note":null}""",
            )
        assertEquals("ABCD-EFGH-JKMN", created.code)
    }

    @Test
    fun problemCodesMapToErrors() {
        val cases =
            mapOf(
                "invalid_credentials" to AuthError.InvalidCredentials,
                "invite_invalid" to AuthError.InviteInvalid,
                "email_taken" to AuthError.EmailTaken,
                "weak_password" to AuthError.WeakPassword,
                "validation_error" to AuthError.InvalidEmail,
                "account_disabled" to AuthError.AccountDisabled,
                "token_invalid" to AuthError.TokenInvalid,
                "refresh_reused" to AuthError.RefreshReused,
                "forbidden" to AuthError.Forbidden,
            )
        cases.forEach { (code, error) -> assertEquals(error, mapProblem(400, code), code) }
        assertEquals(AuthError.RateLimited(30), mapProblem(429, "rate_limited", 30))
        assertEquals(AuthError.RateLimited(null), mapProblem(429, "rate_limited"))
        assertEquals(AuthError.NotFound, mapProblem(404, null))
        assertEquals(AuthError.Unknown(500, "boom"), mapProblem(500, "boom"))
    }

    @Test
    fun inviteNormalization() {
        val table =
            mapOf(
                "abcd-efgh-jkmn" to "ABCDEFGHJKMN",
                " ABCD EFGH JKMN " to "ABCDEFGHJKMN",
                "ABCD-EFGH-JKMN" to "ABCDEFGHJKMN",
                "oooo-iiii-llll" to "000011111111",
                "0O1I-lL23-4567" to "001111234567",
                "a-b c\tdEFGHJKMN" to "ABCDEFGHJKMN",
                "" to "",
            )
        table.forEach { (input, expected) -> assertEquals(expected, InviteCode.normalize(input), input) }
    }

    @Test
    fun inviteValidity() {
        assertTrue(InviteCode.isValid(InviteCode.normalize("abcd-efgh-jkmn")))
        assertTrue(InviteCode.isValid("0123456789AB"))
        assertFalse(InviteCode.isValid("ABCDEFGHJKM"))
        assertFalse(InviteCode.isValid("ABCDEFGHJKMNP"))
        assertFalse(InviteCode.isValid("ABCDEFGHJKMU"))
        assertFalse(InviteCode.isValid("ABCDEFGHJKM!"))
    }

    @Test
    fun emailAndPasswordValidation() {
        assertEquals("a@b.ru", AuthValidation.normalizeEmail("  A@B.Ru "))
        assertTrue(AuthValidation.isValidEmail("a@b.ru"))
        listOf("", "a", "a@b", "a@@b.ru", "a b@c.ru", "a@b.", "@b.ru").forEach {
            assertFalse(AuthValidation.isValidEmail(it), it)
        }
        assertFalse(AuthValidation.isValidNewPassword("123456789"))
        assertTrue(AuthValidation.isValidNewPassword("1234567890"))
        assertTrue(AuthValidation.isValidNewPassword("x".repeat(128)))
        assertFalse(AuthValidation.isValidNewPassword("x".repeat(129)))
    }
}

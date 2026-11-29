package app.vyta.shared.auth

import kotlin.test.Test
import kotlin.test.assertFalse

class RedactionTest {
    private val secrets =
        listOf("S3CRET-ACCESS", "S3CRET-REFRESH", "S3CRET-PASSWORD", "S3CRET-INVITE", "S3CRET@mail.ru", "S3CRET-CODE")

    @Test
    fun toStringNeverContainsSecrets() {
        val user = User("u", "a@b.ru", "user")
        val texts =
            listOf(
                SessionDto("S3CRET-ACCESS", "S3CRET-REFRESH", "bearer", 900, user),
                StoredSession("S3CRET-ACCESS", 1L, "S3CRET-REFRESH", user),
                LoginRequest("S3CRET@mail.ru", "S3CRET-PASSWORD"),
                RegisterStartRequest("S3CRET-INVITE", "S3CRET@mail.ru"),
                VerifyCodeRequest("S3CRET@mail.ru", "S3CRET-CODE"),
                RegistrationTokenResponse("S3CRET-ACCESS", 600),
                ResetTokenResponse("S3CRET-ACCESS", 600),
                RegisterCompleteRequest("S3CRET-ACCESS", "S3CRET-PASSWORD"),
                ResetPasswordRequest("S3CRET-ACCESS", "S3CRET-PASSWORD"),
                VerifiedToken("S3CRET-ACCESS", 600),
                ForgotPasswordRequest("S3CRET@mail.ru"),
                RefreshRequest("S3CRET-REFRESH"),
                LogoutRequest("S3CRET-REFRESH"),
                CreatedInvite("1", "S3CRET-INVITE", "e"),
            ).map { it.toString() }
        texts.forEach { text -> secrets.forEach { assertFalse(it in text, "$it leaked in $text") } }
    }
}

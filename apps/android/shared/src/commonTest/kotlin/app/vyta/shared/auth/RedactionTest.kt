package app.vyta.shared.auth

import kotlin.test.Test
import kotlin.test.assertFalse

class RedactionTest {
    private val secrets =
        listOf("S3CRET-ACCESS", "S3CRET-REFRESH", "S3CRET-PASSWORD", "S3CRET-INVITE", "S3CRET@mail.ru")

    @Test
    fun toStringNeverContainsSecrets() {
        val user = User("u", "a@b.ru", "user")
        val texts =
            listOf(
                SessionDto("S3CRET-ACCESS", "S3CRET-REFRESH", "bearer", 900, user),
                StoredSession("S3CRET-ACCESS", 1L, "S3CRET-REFRESH", user),
                LoginRequest("S3CRET@mail.ru", "S3CRET-PASSWORD"),
                RegisterRequest("S3CRET-INVITE", "S3CRET@mail.ru", "S3CRET-PASSWORD"),
                RefreshRequest("S3CRET-REFRESH"),
                LogoutRequest("S3CRET-REFRESH"),
                CreatedInvite("1", "S3CRET-INVITE", "e"),
            ).map { it.toString() }
        texts.forEach { text -> secrets.forEach { assertFalse(it in text, "$it leaked in $text") } }
    }
}

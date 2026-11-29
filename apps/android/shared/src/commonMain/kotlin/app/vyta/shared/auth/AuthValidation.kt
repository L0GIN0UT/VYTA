package app.vyta.shared.auth

object AuthValidation {
    const val PASSWORD_MIN = 10
    const val PASSWORD_MAX = 128
    private const val EMAIL_MAX = 254
    private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s.]+$")

    fun normalizeEmail(email: String): String = email.trim().lowercase()

    /** Expects an already normalized email. */
    fun isValidEmail(email: String): Boolean = email.length <= EMAIL_MAX && emailRegex.matches(email)

    fun isValidNewPassword(password: String): Boolean = password.length in PASSWORD_MIN..PASSWORD_MAX
}

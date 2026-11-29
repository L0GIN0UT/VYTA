package app.vyta.shared.presentation.profile

/** "anna@mail.ru" becomes "a***@mail.ru": enough to recognise the address without showing it whole. */
object MaskedEmail {
    private const val MASK = "***"

    fun of(email: String): String {
        val at = email.lastIndexOf('@')
        return if (at <= 0) email else email.substring(0, 1) + MASK + email.substring(at)
    }
}

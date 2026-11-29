package app.vyta.shared.auth

object InviteCode {
    const val LENGTH = 12
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** Strips dashes/whitespace, uppercases and maps Crockford look-alikes (I and L to 1, O to 0). */
    fun normalize(input: String): String =
        buildString {
            for (ch in input.uppercase()) {
                when {
                    ch == '-' || ch.isWhitespace() -> Unit
                    ch == 'I' || ch == 'L' -> append('1')
                    ch == 'O' -> append('0')
                    else -> append(ch)
                }
            }
        }

    /** True when the (already normalized) code has the right length and alphabet. */
    fun isValid(normalized: String): Boolean = normalized.length == LENGTH && normalized.all { it in CROCKFORD }
}

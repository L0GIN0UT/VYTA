package app.vyta.ui.auth

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

private const val GROUP = 4
private const val SEPARATOR = '-'

/**
 * Draws an invite as `ABCD-EFGH-JKMN` while the field (and the ViewModel) hold it without separators, so typing,
 * deleting and pasting never fight over the dashes. The offset mapping keeps the caret where the user expects it.
 */
object InviteVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val shown = raw.chunked(GROUP).joinToString(SEPARATOR.toString())
        return TransformedText(AnnotatedString(shown), InviteOffsets(raw.length))
    }
}

private class InviteOffsets(
    private val rawLength: Int,
) : OffsetMapping {
    /** A dash sits before every character whose index is a positive multiple of four. */
    override fun originalToTransformed(offset: Int): Int = offset + (offset - 1).coerceAtLeast(0) / GROUP

    /** In "ABCD-EFGH-JKMN" an offset t has t / 5 dashes before it. */
    override fun transformedToOriginal(offset: Int): Int = (offset - offset / (GROUP + 1)).coerceIn(0, rawLength)
}

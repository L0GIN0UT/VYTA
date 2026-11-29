package app.vyta.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.vyta.R
import app.vyta.shared.presentation.profile.NewPasswordIssue
import app.vyta.shared.presentation.profile.SubmitBlocker
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalTime

@Composable
fun SubmitBlocker.text(): String =
    stringResource(
        when (this) {
            SubmitBlocker.ENTER_CURRENT_AND_NEW -> R.string.password_blocker_current_and_new
            SubmitBlocker.ENTER_CURRENT -> R.string.password_blocker_current
            SubmitBlocker.ENTER_NEW -> R.string.password_blocker_new
            SubmitBlocker.NEW_TOO_SHORT -> R.string.password_blocker_short
            SubmitBlocker.NEW_TOO_LONG -> R.string.password_blocker_long
            SubmitBlocker.SAME_AS_CURRENT -> R.string.password_blocker_same
            SubmitBlocker.REPEAT_NEW -> R.string.password_blocker_repeat_new
            SubmitBlocker.REPEAT_MISMATCH -> R.string.password_blocker_mismatch
            SubmitBlocker.FIX_CURRENT -> R.string.password_blocker_fix_current
            SubmitBlocker.NEW_REJECTED -> R.string.password_blocker_rejected
        },
    )

@Composable
fun NewPasswordIssue.text(): String =
    when (this) {
        is NewPasswordIssue.TooShort -> stringResource(R.string.password_new_short, length, missing)
        NewPasswordIssue.TooLong -> stringResource(R.string.password_new_long)
        NewPasswordIssue.SameAsCurrent -> stringResource(R.string.password_new_same)
        NewPasswordIssue.Rejected -> stringResource(R.string.password_new_rejected)
    }

/** [text] with the first occurrence of [emphasis] (the masked address) in bold ink, as in the mockups. */
@Composable
fun emphasized(text: String, emphasis: String): AnnotatedString {
    val start = text.indexOf(emphasis)
    return buildAnnotatedString {
        if (emphasis.isEmpty() || start < 0) {
            append(text)
        } else {
            append(text.substring(0, start))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = VytaTheme.colors.ink)) { append(emphasis) }
            append(text.substring(start + emphasis.length))
        }
    }
}

/** "0:45". */
fun formatCountdown(seconds: Int): String =
    "${seconds / SECONDS_PER_MINUTE}:${(seconds % SECONDS_PER_MINUTE).toString().padStart(2, '0')}"

private const val SECONDS_PER_MINUTE = 60

/** "09:05" for the time a code lock ends. */
fun formatTime(time: LocalTime): String =
    "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

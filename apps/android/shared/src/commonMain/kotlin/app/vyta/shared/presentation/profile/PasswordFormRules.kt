package app.vyta.shared.presentation.profile

import app.vyta.shared.auth.AuthValidation

/** Why the "send code" / "save" button is off; the UI turns it into the sentence above the button. */
enum class SubmitBlocker {
    ENTER_CURRENT_AND_NEW,
    ENTER_CURRENT,
    ENTER_NEW,
    NEW_TOO_SHORT,
    NEW_TOO_LONG,
    SAME_AS_CURRENT,
    REPEAT_NEW,
    REPEAT_MISMATCH,
    FIX_CURRENT,

    /** The server refused this very password: edit it first. */
    NEW_REJECTED,
}

/** Problem shown under the new-password field. */
sealed interface NewPasswordIssue {
    data class TooShort(
        val length: Int,
        val missing: Int,
    ) : NewPasswordIssue

    data object TooLong : NewPasswordIssue

    data object SameAsCurrent : NewPasswordIssue

    /** The server refused the password. */
    data object Rejected : NewPasswordIssue
}

/** Pure rules of the change-password form; [current] is null in the flows that do not ask for it. */
object PasswordFormRules {
    fun newPasswordIssue(current: String?, new: String): NewPasswordIssue? =
        when {
            new.isEmpty() -> {
                null
            }

            new.length < AuthValidation.PASSWORD_MIN -> {
                NewPasswordIssue.TooShort(new.length, AuthValidation.PASSWORD_MIN - new.length)
            }

            new.length > AuthValidation.PASSWORD_MAX -> {
                NewPasswordIssue.TooLong
            }

            current != null && new == current -> {
                NewPasswordIssue.SameAsCurrent
            }

            else -> {
                null
            }
        }

    fun repeatMismatch(new: String, repeat: String): Boolean =
        newPasswordIssue(null, new) == null && new.isNotEmpty() && repeat.isNotEmpty() && repeat != new

    /** Null when the form may be submitted. */
    fun blocker(
        current: String?,
        new: String,
        repeat: String,
        currentWrong: Boolean,
    ): SubmitBlocker? {
        val issue = newPasswordIssue(current, new)
        return when {
            current != null && current.isEmpty() && new.isEmpty() -> SubmitBlocker.ENTER_CURRENT_AND_NEW
            current != null && current.isEmpty() -> SubmitBlocker.ENTER_CURRENT
            new.isEmpty() -> SubmitBlocker.ENTER_NEW
            issue is NewPasswordIssue.TooShort -> SubmitBlocker.NEW_TOO_SHORT
            issue is NewPasswordIssue.TooLong -> SubmitBlocker.NEW_TOO_LONG
            issue is NewPasswordIssue.SameAsCurrent -> SubmitBlocker.SAME_AS_CURRENT
            repeat.isEmpty() -> SubmitBlocker.REPEAT_NEW
            repeat != new -> SubmitBlocker.REPEAT_MISMATCH
            currentWrong -> SubmitBlocker.FIX_CURRENT
            else -> null
        }
    }
}

package app.vyta.shared.presentation.profile

import kotlinx.datetime.LocalTime

/** Which door the user came in by: with the current password, or "Не помню текущий пароль". */
enum class PasswordFlow { KNOWN, FORGOT }

enum class ChangePasswordStep { FORM, CODE, NEW_PASSWORD }

/** Typed values of the three fields. Held in memory only: passwords are never saved anywhere. */
data class PasswordFields(
    val current: String = "",
    val new: String = "",
    val repeat: String = "",
    val showCurrent: Boolean = false,
    val showNew: Boolean = false,
    val showRepeat: Boolean = false,
) {
    override fun toString() = "PasswordFields(<redacted>)"
}

sealed interface CodeProblem {
    data class WrongCode(
        val attemptsLeft: Int,
    ) : CodeProblem

    /** All attempts of this code are used; a new one has to be requested. */
    data object Dead : CodeProblem

    /** The server limits code entry until [unlockAt] (local time); the screen opens again by itself. */
    data class Locked(
        val unlockAt: LocalTime,
        val retryAfterSeconds: Long,
    ) : CodeProblem

    data object Network : CodeProblem

    data object Failed : CodeProblem
}

enum class FormBanner { NETWORK, RATE_LIMITED, FAILED }

data class CodeState(
    val digits: String = "",
    /** After a wrong code the cells stay red until the first key press clears them. */
    val stale: Boolean = false,
    val checking: Boolean = false,
    val problem: CodeProblem? = null,
    val resendInSeconds: Int = 0,
    val resending: Boolean = false,
    /** A new code was just sent; shown until the user types. */
    val justResent: Boolean = false,
) {
    // The digits are the secret itself: they never reach a log or a crash report.
    override fun toString() = "CodeState(checking=$checking, problem=$problem, resendInSeconds=$resendInSeconds)"
}

data class ChangePasswordUiState(
    val step: ChangePasswordStep = ChangePasswordStep.FORM,
    val flow: PasswordFlow = PasswordFlow.KNOWN,
    val maskedEmail: String = "",
    val fields: PasswordFields = PasswordFields(),
    val currentWrong: Boolean = false,
    val newIssue: NewPasswordIssue? = null,
    val repeatMismatch: Boolean = false,
    /** Null when the current step may be submitted. */
    val blocker: SubmitBlocker? = SubmitBlocker.ENTER_CURRENT_AND_NEW,
    val busy: Boolean = false,
    val banner: FormBanner? = null,
    val code: CodeState = CodeState(),
    val leaveDialog: Boolean = false,
)

sealed interface ChangePasswordEvent {
    data class CurrentChanged(
        val value: String,
    ) : ChangePasswordEvent {
        override fun toString() = "CurrentChanged(<redacted>)"
    }

    data class NewChanged(
        val value: String,
    ) : ChangePasswordEvent {
        override fun toString() = "NewChanged(<redacted>)"
    }

    data class RepeatChanged(
        val value: String,
    ) : ChangePasswordEvent {
        override fun toString() = "RepeatChanged(<redacted>)"
    }

    data object ToggleCurrent : ChangePasswordEvent

    data object ToggleNew : ChangePasswordEvent

    data object ToggleRepeat : ChangePasswordEvent

    /** "Отправить код" on the form, "Сохранить пароль" on the new-password step. */
    data object Submit : ChangePasswordEvent

    data object ForgotCurrent : ChangePasswordEvent

    data class CodeChanged(
        val raw: String,
    ) : ChangePasswordEvent {
        override fun toString() = "CodeChanged(<redacted>)"
    }

    /** Submit the digits again after a network error. */
    data object RetryCode : ChangePasswordEvent

    data object ResendCode : ChangePasswordEvent

    data object Back : ChangePasswordEvent

    data object ConfirmLeave : ChangePasswordEvent

    data object DismissLeave : ChangePasswordEvent
}

sealed interface ChangePasswordEffect {
    /** The password was changed; leave the flow (the snackbar is posted separately). */
    data object Finished : ChangePasswordEffect

    /** Leave without changing anything. */
    data object Leave : ChangePasswordEffect
}

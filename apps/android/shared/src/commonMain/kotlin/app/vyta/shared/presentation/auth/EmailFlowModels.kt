package app.vyta.shared.presentation.auth

import app.vyta.shared.auth.AuthValidation

/** The two e-mail-code flows that share one state machine: creating an account and recovering a password. */
enum class EmailFlowKind { REGISTER, RESET }

enum class EmailFlowStep {
    /** Invite code (register only) and e-mail. */
    START,
    CODE,
    PASSWORD,

    /** Password reset finished; registration has no such step: the new session switches the app graph. */
    DONE,
}

enum class InviteError {
    /** Fewer than 12 characters (or not typed at all). */
    INCOMPLETE,

    /** Wrong alphabet locally, or refused by the server. */
    INVALID,
}

enum class EmailError { EMPTY, INVALID }

/** Failures of the first step that are not about one field; shown as a banner with a retry. */
sealed interface StartBanner {
    data object Network : StartBanner

    data object Unknown : StartBanner

    /** A code was requested again too soon; [seconds] until the next one may be asked for, when known. */
    data class Cooldown(
        val seconds: Long?,
    ) : StartBanner
}

data class StartFormState(
    /** Normalized invite without separators (up to 12 characters); the dashes are drawn by the UI. */
    val invite: String = "",
    val email: String = "",
    val inviteError: InviteError? = null,
    val emailError: EmailError? = null,
    val banner: StartBanner? = null,
    val busy: Boolean = false,
)

/** What is wrong with the code step right now. [NONE] is the normal "type the code" state. */
enum class CodeProblem {
    NONE,

    /** The server refused the code; [CodeState.attemptsLeft] attempts remain. */
    WRONG,

    /** The last attempt was spent: only a new code helps. */
    DEAD,

    /** The code is older than its lifetime. */
    EXPIRED,

    /** Too many failed verifications: input is closed until [CodeState.lockedUntilMillis]. */
    LOCKED,

    /** The check could not reach the server; the attempt was not spent. */
    NETWORK,

    /** Asking for a new code could not reach the server. */
    RESEND_NETWORK,
}

data class CodeState(
    val digits: String = "",
    val problem: CodeProblem = CodeProblem.NONE,
    val attemptsLeft: Int = EmailFlowViewModel.MAX_CODE_ATTEMPTS,
    val checking: Boolean = false,
    /** Seconds until a new code may be requested; 0 when it may be requested now. */
    val resendSecondsLeft: Int = 0,
    /** A new code was just sent (the old one no longer works): shown until the user types. */
    val resent: Boolean = false,
    val lockedUntilMillis: Long? = null,
    /** A request for a new code is in flight: the button is disabled so two taps send one request. */
    val resending: Boolean = false,
    /** The last request for a new code failed; shown next to a dead or expired code without reopening the field. */
    val resendFailed: Boolean = false,
) {
    // The digits are a live credential: never printed.
    override fun toString() = "CodeState(problem=$problem, attemptsLeft=$attemptsLeft, checking=$checking)"

    val isFull: Boolean get() = digits.length == AuthValidation.CODE_LENGTH
}

enum class PasswordError {
    /** The server judged the password too weak (it applies its own rules beyond the length). */
    WEAK,

    /** The e-mail confirmation ran out of time; the user has to ask for a new code. */
    TOKEN_EXPIRED,

    NETWORK,
    UNKNOWN,
}

/** Why the "create / save" button is disabled; the UI turns it into a spoken reason. */
enum class PasswordBlock { TOO_SHORT, REPEAT_EMPTY, MISMATCH }

data class PasswordState(
    val password: String = "",
    val repeat: String = "",
    val error: PasswordError? = null,
    val busy: Boolean = false,
) {
    override fun toString() = "PasswordState(error=$error, busy=$busy)"

    val length: Int get() = password.length

    val isTooShort: Boolean get() = password.length < AuthValidation.PASSWORD_MIN

    /** The repeat field disagrees with the password, shown only once something was typed there. */
    val mismatch: Boolean get() = repeat.isNotEmpty() && repeat != password

    val block: PasswordBlock?
        get() =
            when {
                isTooShort || password.length > AuthValidation.PASSWORD_MAX -> PasswordBlock.TOO_SHORT
                repeat.isEmpty() -> PasswordBlock.REPEAT_EMPTY
                repeat != password -> PasswordBlock.MISMATCH
                else -> null
            }
}

data class EmailFlowUiState(
    val kind: EmailFlowKind,
    val step: EmailFlowStep = EmailFlowStep.START,
    val start: StartFormState = StartFormState(),
    val code: CodeState = CodeState(),
    val password: PasswordState = PasswordState(),
    /** "Прервать регистрацию?" is open. */
    val leaveDialog: Boolean = false,
    /** The address a code went to (normalized), for the code step's subtitle. */
    val sentTo: String = "",
)

sealed interface EmailFlowEvent {
    data class InviteChanged(
        val text: String,
    ) : EmailFlowEvent

    data class EmailChanged(
        val text: String,
    ) : EmailFlowEvent

    data object SubmitStart : EmailFlowEvent

    /** Typed or pasted text of the code field; anything but digits is dropped. */
    data class CodeChanged(
        val text: String,
    ) : EmailFlowEvent

    /** Retry after a network failure of the check. */
    data object SubmitCode : EmailFlowEvent

    data object Resend : EmailFlowEvent

    /** From the code step back to the first one, keeping what was typed. */
    data object ChangeEmail : EmailFlowEvent

    data class PasswordChanged(
        val text: String,
    ) : EmailFlowEvent

    data class RepeatChanged(
        val text: String,
    ) : EmailFlowEvent

    data object SubmitPassword : EmailFlowEvent

    /** System back or the top-bar arrow. */
    data object Back : EmailFlowEvent

    data object ConfirmLeave : EmailFlowEvent

    data object DismissLeave : EmailFlowEvent

    /** The confirmation token ran out: go back to the first step and start over. */
    data object RestartFlow : EmailFlowEvent

    data object GoToLogin : EmailFlowEvent
}

sealed interface EmailFlowEffect {
    /** Leave the flow (pop the screen). */
    data object Close : EmailFlowEffect

    /** Password was reset: open sign-in with [email] filled in. */
    data class ToLogin(
        val email: String,
    ) : EmailFlowEffect
}

package app.vyta.shared.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.AuthValidation
import app.vyta.shared.auth.InviteCode
import app.vyta.shared.auth.VerifiedToken
import app.vyta.shared.common.AppClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One state machine for both e-mail-code flows (registration and password recovery): e-mail (and invite), the
 * 6-digit code, a new password. The steps only differ in which repository calls they make.
 *
 * The number of wrong attempts is counted here (the server answers every bad code the same way), so the user
 * sees "осталось N попыток" and a dead code. Passwords live only in this state, never in a saved handle.
 */
@Suppress("TooManyFunctions")
class EmailFlowViewModel(
    private val kind: EmailFlowKind,
    private val auth: AuthRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EmailFlowUiState(kind))
    val state: StateFlow<EmailFlowUiState> = mutableState.asStateFlow()

    private val effectChannel = Channel<EmailFlowEffect>(Channel.BUFFERED)
    val effects: Flow<EmailFlowEffect> = effectChannel.receiveAsFlow()

    private var token: VerifiedToken? = null
    private var codeSentAtMillis: Long = 0L
    private var ticker: Job? = null

    fun onEvent(event: EmailFlowEvent) {
        when (event) {
            is EmailFlowEvent.InviteChanged -> {
                editStart { copy(invite = formatInvite(event.text), inviteError = null, banner = null) }
            }

            is EmailFlowEvent.EmailChanged -> {
                editStart { copy(email = event.text, emailError = null, banner = null) }
            }

            EmailFlowEvent.SubmitStart -> {
                submitStart()
            }

            is EmailFlowEvent.CodeChanged -> {
                onCodeChanged(event.text)
            }

            EmailFlowEvent.SubmitCode -> {
                submitCode()
            }

            EmailFlowEvent.Resend -> {
                resend()
            }

            EmailFlowEvent.ChangeEmail -> {
                goToStart()
            }

            is EmailFlowEvent.PasswordChanged -> {
                editPassword { copy(password = event.text, error = null) }
            }

            is EmailFlowEvent.RepeatChanged -> {
                editPassword { copy(repeat = event.text, error = null) }
            }

            EmailFlowEvent.SubmitPassword -> {
                submitPassword()
            }

            else -> {
                onNavigationEvent(event)
            }
        }
    }

    private fun onNavigationEvent(event: EmailFlowEvent) {
        when (event) {
            EmailFlowEvent.Back -> {
                back()
            }

            EmailFlowEvent.ConfirmLeave -> {
                mutableState.update { it.copy(leaveDialog = false) }
                effectChannel.trySend(EmailFlowEffect.Close)
            }

            EmailFlowEvent.DismissLeave -> {
                mutableState.update { it.copy(leaveDialog = false) }
            }

            EmailFlowEvent.RestartFlow -> {
                token = null
                mutableState.update { it.copy(password = PasswordState(), code = CodeState()) }
                goToStart()
            }

            EmailFlowEvent.GoToLogin -> {
                effectChannel.trySend(EmailFlowEffect.ToLogin(normalizedEmail()))
            }

            else -> {
                Unit
            }
        }
    }

    // --- start step ---------------------------------------------------------------------------------------------

    private fun editStart(change: StartFormState.() -> StartFormState) =
        mutableState.update { it.copy(start = it.start.change()) }

    private fun normalizedEmail() = AuthValidation.normalizeEmail(mutableState.value.start.email)

    private fun submitStart() {
        val form = mutableState.value.start
        if (form.busy) return
        val inviteError = if (kind == EmailFlowKind.REGISTER) validateInvite(form.invite) else null
        val emailError = validateEmail(form.email)
        if (inviteError != null || emailError != null) {
            editStart { copy(inviteError = inviteError, emailError = emailError, banner = null) }
            return
        }
        editStart { copy(busy = true, banner = null) }
        viewModelScope.launch { handleStartResult(sendCode()) }
    }

    private suspend fun sendCode(): AuthResult<Unit> {
        val form = mutableState.value.start
        return when (kind) {
            EmailFlowKind.REGISTER -> auth.registerStart(form.invite, form.email)
            EmailFlowKind.RESET -> auth.passwordForgot(form.email)
        }
    }

    private fun handleStartResult(result: AuthResult<Unit>) {
        when (result) {
            is AuthResult.Success -> {
                onCodeSent()
                mutableState.update {
                    it.copy(
                        step = EmailFlowStep.CODE,
                        sentTo = normalizedEmail(),
                        start = it.start.copy(busy = false),
                    )
                }
            }

            is AuthResult.Failure -> {
                editStart { startFailure(result.error) }
            }
        }
    }

    private fun StartFormState.startFailure(error: AuthError): StartFormState =
        when (error) {
            AuthError.InviteInvalid -> copy(busy = false, inviteError = InviteError.INVALID)
            AuthError.InvalidEmail -> copy(busy = false, emailError = EmailError.INVALID)
            AuthError.Network -> copy(busy = false, banner = StartBanner.Network)
            is AuthError.CodeCooldown -> copy(busy = false, banner = StartBanner.Cooldown(error.retryAfterSeconds))
            is AuthError.RateLimited -> copy(busy = false, banner = StartBanner.Cooldown(error.retryAfterSeconds))
            else -> copy(busy = false, banner = StartBanner.Unknown)
        }

    private fun validateInvite(text: String): InviteError? {
        val normalized = InviteCode.normalize(text)
        return when {
            normalized.length < InviteCode.LENGTH -> InviteError.INCOMPLETE
            !InviteCode.isValid(normalized) -> InviteError.INVALID
            else -> null
        }
    }

    private fun validateEmail(text: String): EmailError? {
        val mail = AuthValidation.normalizeEmail(text)
        return when {
            mail.isEmpty() -> EmailError.EMPTY
            !AuthValidation.isValidEmail(mail) -> EmailError.INVALID
            else -> null
        }
    }

    private fun goToStart() {
        ticker?.cancel()
        mutableState.update { it.copy(step = EmailFlowStep.START, code = CodeState()) }
    }

    // --- code step ----------------------------------------------------------------------------------------------

    private fun onCodeSent() {
        codeSentAtMillis = clock.nowMillis()
        startResendTimer(RESEND_COOLDOWN_SECONDS)
        mutableState.update { it.copy(code = CodeState(resendSecondsLeft = RESEND_COOLDOWN_SECONDS)) }
    }

    private fun startResendTimer(seconds: Int) {
        ticker?.cancel()
        mutableState.update { it.copy(code = it.code.copy(resendSecondsLeft = seconds)) }
        ticker =
            viewModelScope.launch {
                while (mutableState.value.code.resendSecondsLeft > 0) {
                    delay(ONE_SECOND_MILLIS)
                    mutableState.update {
                        it.copy(
                            code = it.code.copy(resendSecondsLeft = (it.code.resendSecondsLeft - 1).coerceAtLeast(0)),
                        )
                    }
                }
            }
    }

    private fun editCode(change: CodeState.() -> CodeState) = mutableState.update { it.copy(code = it.code.change()) }

    private fun onCodeChanged(text: String) {
        val code = mutableState.value.code
        if (code.checking || code.problem == CodeProblem.DEAD || code.problem == CodeProblem.LOCKED) return
        val digits =
            when {
                // After a wrong code the first keystroke starts over: typing replaces, deleting clears.
                code.problem == CodeProblem.WRONG && text.length > code.digits.length &&
                    text.startsWith(
                        code.digits,
                    )
                -> {
                    onlyDigits(text.removePrefix(code.digits))
                }

                code.problem == CodeProblem.WRONG && text.length <= code.digits.length -> {
                    ""
                }

                else -> {
                    onlyDigits(text)
                }
            }.take(AuthValidation.CODE_LENGTH)
        val cleared = if (code.problem == CodeProblem.WRONG) CodeProblem.NONE else code.problem
        editCode {
            copy(
                digits = digits,
                problem =
                    if (cleared == CodeProblem.EXPIRED ||
                        cleared == CodeProblem.RESEND_NETWORK
                    ) {
                        cleared
                    } else {
                        CodeProblem.NONE
                    },
                resent = false,
            )
        }
        if (digits.length == AuthValidation.CODE_LENGTH) submitCode()
    }

    private fun onlyDigits(text: String) = text.filter { it in '0'..'9' }

    private fun submitCode() {
        val code = mutableState.value.code
        val blocked = code.problem == CodeProblem.DEAD || code.problem == CodeProblem.LOCKED
        if (!code.isFull || code.checking || blocked) return
        editCode { copy(checking = true, problem = CodeProblem.NONE) }
        viewModelScope.launch {
            val email = mutableState.value.start.email
            val result =
                when (kind) {
                    EmailFlowKind.REGISTER -> auth.registerVerify(email, code.digits)
                    EmailFlowKind.RESET -> auth.passwordVerify(email, code.digits)
                }
            when (result) {
                is AuthResult.Success -> {
                    token = result.value
                    ticker?.cancel()
                    mutableState.update {
                        it.copy(
                            step = EmailFlowStep.PASSWORD,
                            code = it.code.copy(checking = false),
                        )
                    }
                }

                is AuthResult.Failure -> {
                    editCode { afterVerifyFailure(result.error) }
                }
            }
        }
    }

    private fun CodeState.afterVerifyFailure(error: AuthError): CodeState =
        when (error) {
            AuthError.CodeInvalid -> {
                afterWrongCode()
            }

            is AuthError.RateLimited -> {
                copy(
                    checking = false,
                    problem = CodeProblem.LOCKED,
                    lockedUntilMillis =
                        clock.nowMillis() + (error.retryAfterSeconds ?: LOCK_DEFAULT_SECONDS) * MILLIS_PER_SECOND,
                )
            }

            else -> {
                copy(checking = false, problem = CodeProblem.NETWORK)
            }
        }

    private fun CodeState.afterWrongCode(): CodeState {
        if (clock.nowMillis() - codeSentAtMillis >
            CODE_TTL_MILLIS
        ) {
            return copy(checking = false, problem = CodeProblem.EXPIRED)
        }
        val left = attemptsLeft - 1
        return copy(
            checking = false,
            attemptsLeft = left.coerceAtLeast(0),
            problem = if (left <= 0) CodeProblem.DEAD else CodeProblem.WRONG,
        )
    }

    private fun resend() {
        val code = mutableState.value.code
        if (code.resendSecondsLeft > 0 || code.checking || code.problem == CodeProblem.LOCKED) return
        viewModelScope.launch {
            when (val result = sendCode()) {
                is AuthResult.Success -> {
                    onCodeSent()
                    editCode { copy(resent = true) }
                }

                is AuthResult.Failure -> {
                    val error = result.error
                    if (error is AuthError.CodeCooldown) {
                        startResendTimer((error.retryAfterSeconds ?: RESEND_COOLDOWN_SECONDS.toLong()).toInt())
                    } else {
                        editCode { copy(problem = CodeProblem.RESEND_NETWORK) }
                    }
                }
            }
        }
    }

    // --- password step ------------------------------------------------------------------------------------------

    private fun editPassword(change: PasswordState.() -> PasswordState) =
        mutableState.update { it.copy(password = it.password.change()) }

    private fun submitPassword() {
        val form = mutableState.value.password
        val verified = token
        if (form.busy || form.block != null || verified == null) return
        editPassword { copy(busy = true, error = null) }
        viewModelScope.launch {
            when (kind) {
                EmailFlowKind.REGISTER -> finishRegistration(verified, form.password)
                EmailFlowKind.RESET -> finishReset(verified, form.password)
            }
        }
    }

    private suspend fun finishRegistration(verified: VerifiedToken, password: String) {
        // On success the session starts and the app switches graph by itself; nothing to navigate here.
        when (val result = auth.registerComplete(verified, password)) {
            is AuthResult.Success -> Unit
            is AuthResult.Failure -> editPassword { copy(busy = false, error = passwordError(result.error)) }
        }
    }

    private suspend fun finishReset(verified: VerifiedToken, password: String) {
        when (val result = auth.passwordReset(verified, password)) {
            is AuthResult.Success -> {
                token = null
                mutableState.update { it.copy(step = EmailFlowStep.DONE, password = PasswordState()) }
            }

            is AuthResult.Failure -> {
                editPassword { copy(busy = false, error = passwordError(result.error)) }
            }
        }
    }

    private fun passwordError(error: AuthError): PasswordError =
        when (error) {
            AuthError.WeakPassword -> PasswordError.WEAK
            AuthError.FlowTokenInvalid -> PasswordError.TOKEN_EXPIRED
            AuthError.Network -> PasswordError.NETWORK
            else -> PasswordError.UNKNOWN
        }

    // --- back ---------------------------------------------------------------------------------------------------

    private fun back() {
        when (mutableState.value.step) {
            EmailFlowStep.START, EmailFlowStep.DONE -> effectChannel.trySend(EmailFlowEffect.Close)
            EmailFlowStep.CODE -> goToStart()
            EmailFlowStep.PASSWORD -> mutableState.update { it.copy(leaveDialog = true) }
        }
    }

    private fun formatInvite(text: String): String =
        InviteCode
            .normalize(text)
            .take(InviteCode.LENGTH)
            .chunked(INVITE_GROUP)
            .joinToString("-")

    companion object {
        const val MAX_CODE_ATTEMPTS = 5
        const val RESEND_COOLDOWN_SECONDS = 60
        private const val CODE_TTL_MILLIS = 15 * 60_000L
        private const val LOCK_DEFAULT_SECONDS = 3_600L
        private const val ONE_SECOND_MILLIS = 1_000L
        private const val MILLIS_PER_SECOND = 1_000L
        private const val INVITE_GROUP = 4
    }
}

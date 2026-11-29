package app.vyta.shared.presentation.auth

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.AuthValidation
import app.vyta.shared.auth.InviteCode
import app.vyta.shared.auth.VerifiedToken
import app.vyta.shared.common.AppClock
import app.vyta.shared.presentation.NoopLogger
import app.vyta.shared.sync.SyncLogger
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The non-secret part of the flow that survives process death: never a code, token or password. */
@Serializable
internal data class EmailFlowDraft(
    val step: EmailFlowStep = EmailFlowStep.START,
    val email: String = "",
    val sentTo: String = "",
)

/**
 * One state machine for both e-mail-code flows (registration and password recovery): e-mail (and invite), the
 * 6-digit code, a new password. The steps only differ in which repository calls they make.
 *
 * The number of wrong attempts is counted here (the server answers every bad code the same way), so the user
 * sees "осталось N попыток" and a dead code. Passwords and tokens live only in this state, never in the saved
 * handle. The address and invite are captured when the code is requested: later edits of the fields cannot change
 * what is verified or re-sent.
 */
@Suppress("TooManyFunctions")
class EmailFlowViewModel(
    private val kind: EmailFlowKind,
    private val auth: AuthRepository,
    private val clock: AppClock,
    private val saved: SavedStateHandle = SavedStateHandle(),
    private val logger: SyncLogger = NoopLogger,
) : ViewModel() {
    private val mutableState = MutableStateFlow(restoreState())
    val state: StateFlow<EmailFlowUiState> = mutableState.asStateFlow()

    private val effectChannel = Channel<EmailFlowEffect>(Channel.BUFFERED)
    val effects: Flow<EmailFlowEffect> = effectChannel.receiveAsFlow()

    private var token: VerifiedToken? = null
    private var submittedInvite: String = mutableState.value.start.invite
    private var codeSentAtMillis: Long = clock.nowMillis()
    private var ticker: Job? = null
    private var lockTimer: Job? = null
    private var requestJob: Job? = null

    private fun restoreState(): EmailFlowUiState {
        val draft = readDraft()
        val base = EmailFlowUiState(kind)
        draft ?: return base
        // The invite is a secret and is not kept, and a new code for registration needs it: registration resumes at
        // the first step with the address filled in; recovery needs no invite and resumes at the code.
        val resumeAtCode =
            kind == EmailFlowKind.RESET && draft.step == EmailFlowStep.CODE && draft.sentTo.isNotEmpty()
        return base.copy(
            step = if (resumeAtCode) EmailFlowStep.CODE else EmailFlowStep.START,
            start = StartFormState(email = draft.email),
            sentTo = if (resumeAtCode) draft.sentTo else "",
        )
    }

    private fun readDraft(): EmailFlowDraft? {
        val text = saved.get<String>(DRAFT_KEY) ?: return null
        return try {
            Json.decodeFromString<EmailFlowDraft>(text)
        } catch (e: SerializationException) {
            logger.warn("email flow draft discarded: ${e::class.simpleName}")
            null
        } catch (e: IllegalArgumentException) {
            logger.warn("email flow draft discarded: ${e::class.simpleName}")
            null
        }
    }

    private fun persist() {
        val current = mutableState.value
        // The password step is not resumable (its token is gone with the process): it saves as the code step.
        val step = if (current.step == EmailFlowStep.START) EmailFlowStep.START else EmailFlowStep.CODE
        val draft = EmailFlowDraft(step, current.start.email, current.sentTo)
        saved[DRAFT_KEY] = Json.encodeToString(EmailFlowDraft.serializer(), draft)
    }

    fun onEvent(event: EmailFlowEvent) {
        when (event) {
            is EmailFlowEvent.InviteChanged -> {
                editStart {
                    copy(
                        invite = InviteCode.normalize(event.text).take(InviteCode.LENGTH),
                        inviteError = null,
                        banner = null,
                    )
                }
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
                mutableState.update { it.copy(password = PasswordState()) }
                goToStart()
            }

            EmailFlowEvent.GoToLogin -> {
                effectChannel.trySend(EmailFlowEffect.ToLogin(mutableState.value.sentTo.ifEmpty { normalizedEmail() }))
            }

            else -> {
                Unit
            }
        }
    }

    // --- start step ---------------------------------------------------------------------------------------------

    private fun editStart(change: StartFormState.() -> StartFormState) {
        mutableState.update { it.copy(start = it.start.change()) }
        persist()
    }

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
        val email = normalizedEmail()
        submittedInvite = form.invite
        editStart { copy(busy = true, banner = null) }
        requestJob?.cancel()
        requestJob =
            viewModelScope.launch {
                val result = sendCode(submittedInvite, email)
                if (mutableState.value.step != EmailFlowStep.START) return@launch
                handleStartResult(result, email)
            }
    }

    private suspend fun sendCode(invite: String, email: String): AuthResult<Unit> =
        when (kind) {
            EmailFlowKind.REGISTER -> auth.registerStart(invite, email)
            EmailFlowKind.RESET -> auth.passwordForgot(email)
        }

    private fun handleStartResult(result: AuthResult<Unit>, email: String) {
        when (result) {
            is AuthResult.Success -> {
                onCodeSent()
                mutableState.update {
                    it.copy(step = EmailFlowStep.CODE, sentTo = email, start = it.start.copy(busy = false))
                }
                persist()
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

    /** Leaves the code step: everything still in flight for it is cancelled, its late answers never land. */
    private fun goToStart() {
        ticker?.cancel()
        lockTimer?.cancel()
        requestJob?.cancel()
        mutableState.update {
            it.copy(
                step = EmailFlowStep.START,
                code = CodeState(),
                start = it.start.copy(busy = false),
            )
        }
        persist()
    }

    // --- code step ----------------------------------------------------------------------------------------------

    /**
     * A code was requested. The server answers 202 whether or not it sent one, so a re-request keeps the attempts
     * already spent; only a code that was dead or expired starts the count over (the user has to be able to try).
     */
    private fun onCodeSent(keepAttempts: Boolean = false) {
        codeSentAtMillis = clock.nowMillis()
        lockTimer?.cancel()
        val attempts = if (keepAttempts) mutableState.value.code.attemptsLeft else MAX_CODE_ATTEMPTS
        mutableState.update {
            it.copy(code = CodeState(attemptsLeft = attempts, resendSecondsLeft = RESEND_COOLDOWN_SECONDS))
        }
        startResendTimer(RESEND_COOLDOWN_SECONDS)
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
        if (mutableState.value.step != EmailFlowStep.CODE || code.checking || code.resending) return
        if (code.problem == CodeProblem.DEAD || code.problem == CodeProblem.LOCKED) return
        // After a refused or outdated full code the first keystroke starts over: typing replaces it, deleting clears
        // it. Only characters the user just typed are used, so the old code is never sent again by accident.
        val restart = code.isFull && (code.problem == CodeProblem.WRONG || code.problem == CodeProblem.EXPIRED)
        val typed = (if (restart) newlyTyped(code.digits, text) else onlyDigits(text)).take(AuthValidation.CODE_LENGTH)
        val keepProblem = code.problem == CodeProblem.RESEND_NETWORK
        editCode { copy(digits = typed, problem = if (keepProblem) problem else CodeProblem.NONE, resent = false) }
        if (typed.length == AuthValidation.CODE_LENGTH) submitCode()
    }

    /**
     * The digits that were really typed or pasted over an old code. Only an insertion around the old text counts
     * as "typed"; a shorter text is a deletion (nothing is kept) and a rewritten text of the same or longer length
     * is a paste over a selection. Old and new digits are never mixed.
     */
    private fun newlyTyped(old: String, text: String): String {
        if (text.length < old.length) return ""
        val prefix = old.zip(text).takeWhile { (a, b) -> a == b }.size
        val suffix =
            old
                .reversed()
                .zip(text.reversed())
                .takeWhile { (a, b) -> a == b }
                .size
                .coerceAtMost(old.length - prefix)
        val insertion = prefix + suffix == old.length && text.length > old.length
        // A full replacement shares at most a digit or two with the old code by chance at its edges. Anything with
        // more in common (a selection typed over from the keyboard) would mix old and new digits, so it counts as
        // nothing typed.
        val replacement = prefix + suffix <= MAX_CHANCE_OVERLAP && text != old
        return when {
            insertion -> onlyDigits(text.substring(prefix, text.length - suffix))
            replacement -> onlyDigits(text)
            else -> ""
        }
    }

    private fun onlyDigits(text: String) = text.filter { it in '0'..'9' }

    private fun submitCode() {
        val code = mutableState.value.code
        val blocked = code.problem == CodeProblem.DEAD || code.problem == CodeProblem.LOCKED
        val canCheck = code.isFull && !code.checking && !code.resending && !blocked
        if (mutableState.value.step != EmailFlowStep.CODE || !canCheck) return
        editCode { copy(checking = true, problem = CodeProblem.NONE) }
        val email = mutableState.value.sentTo
        requestJob?.cancel()
        requestJob =
            viewModelScope.launch {
                val result =
                    when (kind) {
                        EmailFlowKind.REGISTER -> auth.registerVerify(email, code.digits)
                        EmailFlowKind.RESET -> auth.passwordVerify(email, code.digits)
                    }
                if (mutableState.value.step != EmailFlowStep.CODE) return@launch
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
                        persist()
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
                val seconds = error.retryAfterSeconds ?: LOCK_DEFAULT_SECONDS
                scheduleUnlock(seconds)
                copy(
                    checking = false,
                    problem = CodeProblem.LOCKED,
                    lockedUntilMillis = clock.nowMillis() + seconds * MILLIS_PER_SECOND,
                )
            }

            else -> {
                copy(checking = false, problem = CodeProblem.NETWORK)
            }
        }

    /** The lock lifts by itself when its time comes; the user does not have to leave and come back. */
    private fun scheduleUnlock(seconds: Long) {
        lockTimer?.cancel()
        lockTimer =
            viewModelScope.launch {
                delay(seconds * MILLIS_PER_SECOND)
                editCode {
                    if (problem ==
                        CodeProblem.LOCKED
                    ) {
                        copy(problem = CodeProblem.NONE, digits = "", lockedUntilMillis = null)
                    } else {
                        this
                    }
                }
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
        if (mutableState.value.step != EmailFlowStep.CODE) return
        val busy = code.checking || code.resending
        if (code.resendSecondsLeft > 0 || busy || code.problem == CodeProblem.LOCKED) return
        // Set before the coroutine starts, so a second tap in the same frame is already refused.
        editCode { copy(resending = true) }
        val email = mutableState.value.sentTo
        requestJob?.cancel()
        requestJob =
            viewModelScope.launch {
                val result = sendCode(submittedInvite, email)
                if (mutableState.value.step != EmailFlowStep.CODE) return@launch
                when (result) {
                    is AuthResult.Success -> {
                        val spent = mutableState.value.code.problem
                        onCodeSent(keepAttempts = spent != CodeProblem.DEAD && spent != CodeProblem.EXPIRED)
                        editCode { copy(resent = true) }
                    }

                    is AuthResult.Failure -> {
                        editCode { afterResendFailure(result.error) }
                    }
                }
            }
    }

    private fun CodeState.afterResendFailure(error: AuthError): CodeState {
        val wait =
            when (error) {
                is AuthError.CodeCooldown -> error.retryAfterSeconds ?: RESEND_COOLDOWN_SECONDS.toLong()
                is AuthError.RateLimited -> error.retryAfterSeconds ?: RESEND_COOLDOWN_SECONDS.toLong()
                else -> null
            }
        return if (wait != null) {
            startResendTimer(wait.toInt())
            copy(resending = false)
        } else {
            // A dead or expired code stays dead: the failure is shown next to it, the field stays closed.
            val keep = problem == CodeProblem.DEAD || problem == CodeProblem.EXPIRED
            copy(resending = false, problem = if (keep) problem else CodeProblem.RESEND_NETWORK, resendFailed = true)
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
            EmailFlowStep.START -> effectChannel.trySend(EmailFlowEffect.Close)

            // The system back on the finished screen is "Войти": the address is kept for the sign-in form.
            EmailFlowStep.DONE -> effectChannel.trySend(EmailFlowEffect.ToLogin(mutableState.value.sentTo))

            EmailFlowStep.CODE -> goToStart()

            EmailFlowStep.PASSWORD -> mutableState.update { it.copy(leaveDialog = true) }
        }
    }

    companion object {
        const val MAX_CODE_ATTEMPTS = 5

        // Mirror the server limits (backend email-code config): 15 min lifetime, 60 s resend cooldown, 1 h lock.
        const val RESEND_COOLDOWN_SECONDS = 60
        private const val CODE_TTL_MILLIS = 15 * 60_000L
        private const val LOCK_DEFAULT_SECONDS = 3_600L
        private const val MAX_CHANCE_OVERLAP = 2
        private const val ONE_SECOND_MILLIS = 1_000L
        private const val MILLIS_PER_SECOND = ONE_SECOND_MILLIS
        private const val DRAFT_KEY = "email_flow_draft"
    }
}

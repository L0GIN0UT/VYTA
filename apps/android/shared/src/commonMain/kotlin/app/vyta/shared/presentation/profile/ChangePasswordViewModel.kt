package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.account.AccountPasswordRepository
import app.vyta.shared.account.PASSWORD_CODE_LENGTH
import app.vyta.shared.account.PasswordError
import app.vyta.shared.account.PasswordResult
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.common.AppClock
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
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
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val RESEND_COOLDOWN_SECONDS = 60
private const val MAX_CODE_ATTEMPTS = 5
private const val ONE_SECOND_MILLIS = 1_000L

/** The server locks code entry for an hour at most (auth contract v1); also the answer when it gives no wait time. */
private const val MAX_LOCK_WAIT_SECONDS = 3_600L

/**
 * The whole change-password flow on one screen: form, e-mailed code, and (only when the current password is
 * unknown) the new-password step. Passwords live in this object only; nothing is saved or put in a bundle.
 *
 * The server tells a wrong code from an expired one by the same answer, so attempts are counted here (5 per code,
 * like the server). In the forgot flow the code is checked together with the new password, so a wrong code sends
 * the user back to the code step.
 */
@Suppress("TooManyFunctions") // one small handler per user event
class ChangePasswordViewModel(
    private val passwords: AccountPasswordRepository,
    auth: AuthRepository,
    private val messages: UserMessages,
    private val clock: AppClock,
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            ChangePasswordUiState(
                maskedEmail =
                    (auth.currentUser.value as? SessionState.SignedIn)
                        ?.user
                        ?.email
                        ?.let(MaskedEmail::of)
                        .orEmpty(),
            ),
        )
    val state: StateFlow<ChangePasswordUiState> = _state.asStateFlow()

    private val effectChannel = Channel<ChangePasswordEffect>(Channel.BUFFERED)
    val effects: Flow<ChangePasswordEffect> = effectChannel.receiveAsFlow()

    private var attemptsLeft = MAX_CODE_ATTEMPTS
    private var timer: Job? = null
    private var unlockJob: Job? = null

    /** The password the server refused; the form stays blocked for it until the field is edited. */
    private var lastRefused: String? = null

    @Suppress("CyclomaticComplexMethod") // a flat dispatch over the events
    fun onEvent(event: ChangePasswordEvent) {
        when (event) {
            is ChangePasswordEvent.CurrentChanged -> currentChanged(event.value)
            is ChangePasswordEvent.NewChanged -> edit { it.copy(new = event.value) }
            is ChangePasswordEvent.RepeatChanged -> edit { it.copy(repeat = event.value) }
            ChangePasswordEvent.ToggleCurrent -> edit { it.copy(showCurrent = !it.showCurrent) }
            ChangePasswordEvent.ToggleNew -> edit { it.copy(showNew = !it.showNew) }
            ChangePasswordEvent.ToggleRepeat -> edit { it.copy(showRepeat = !it.showRepeat) }
            ChangePasswordEvent.Submit -> submit()
            ChangePasswordEvent.ForgotCurrent -> forgotCurrent()
            is ChangePasswordEvent.CodeChanged -> codeChanged(event.raw)
            ChangePasswordEvent.RetryCode -> submitCode()
            ChangePasswordEvent.ResendCode -> resend()
            ChangePasswordEvent.Back -> back()
            ChangePasswordEvent.ConfirmLeave -> leave()
            ChangePasswordEvent.DismissLeave -> _state.update { it.copy(leaveDialog = false) }
        }
    }

    // --- Form ---------------------------------------------------------------------------------------------------

    private fun edit(change: (PasswordFields) -> PasswordFields) {
        _state.update { revalidate(it.copy(fields = change(it.fields), banner = null)) }
    }

    private fun currentChanged(value: String) {
        _state.update {
            revalidate(it.copy(fields = it.fields.copy(current = value), currentWrong = false, banner = null))
        }
    }

    /** Recomputes everything derived from the fields. A server refusal of the new password stays until it is edited. */
    private fun revalidate(state: ChangePasswordUiState): ChangePasswordUiState {
        val fields = state.fields
        val current = if (state.flow == PasswordFlow.KNOWN) fields.current else null
        val refused = fields.new.isNotEmpty() && fields.new == lastRefused
        val issue =
            PasswordFormRules.newPasswordIssue(current, fields.new)
                ?: NewPasswordIssue.Rejected.takeIf { refused }
        val blocker = PasswordFormRules.blocker(current, fields.new, fields.repeat, state.currentWrong)
        return state.copy(
            newIssue = issue,
            repeatMismatch = PasswordFormRules.repeatMismatch(fields.new, fields.repeat),
            blocker = if (blocker == null && refused) SubmitBlocker.NEW_REJECTED else blocker,
        )
    }

    private fun submit() {
        val state = _state.value
        if (state.busy || state.blocker != null) return
        when (state.step) {
            ChangePasswordStep.FORM -> startChange(state)
            ChangePasswordStep.NEW_PASSWORD -> completeForgot(state)
            ChangePasswordStep.CODE -> Unit
        }
    }

    private fun startChange(state: ChangePasswordUiState) {
        _state.update { it.copy(busy = true, banner = null) }
        viewModelScope.launch {
            when (val result = passwords.startChange(state.fields.current)) {
                is PasswordResult.Success -> openCodeStep()
                is PasswordResult.Failure -> formFailed(result.error)
            }
        }
    }

    private fun forgotCurrent() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, banner = null) }
        viewModelScope.launch {
            when (val result = passwords.startForgot()) {
                is PasswordResult.Success -> {
                    // Only now the typed fields go: a failed request must not cost the user what they typed.
                    _state.update {
                        revalidate(it.copy(flow = PasswordFlow.FORGOT, fields = PasswordFields(), currentWrong = false))
                    }
                    openCodeStep()
                }

                is PasswordResult.Failure -> {
                    formFailed(result.error)
                }
            }
        }
    }

    private fun formFailed(error: PasswordError) {
        _state.update {
            val banner =
                when (error) {
                    PasswordError.WrongCurrentPassword -> null
                    PasswordError.Network -> FormBanner.NETWORK
                    is PasswordError.RateLimited -> FormBanner.RATE_LIMITED
                    else -> FormBanner.FAILED
                }
            revalidate(
                it.copy(
                    busy = false,
                    banner = banner,
                    currentWrong = error == PasswordError.WrongCurrentPassword,
                ),
            )
        }
    }

    // --- Code ---------------------------------------------------------------------------------------------------

    private fun openCodeStep() {
        attemptsLeft = MAX_CODE_ATTEMPTS
        unlockJob?.cancel()
        _state.update { it.copy(busy = false, step = ChangePasswordStep.CODE, code = CodeState()) }
        startTimer(RESEND_COOLDOWN_SECONDS)
    }

    private fun codeChanged(raw: String) {
        val code = _state.value.code
        if (code.checking || code.resending) return
        if (code.problem == CodeProblem.Dead || code.problem is CodeProblem.Locked) return
        val clean = raw.filter { it in '0'..'9' }
        val digits =
            if (code.stale) {
                // The first key after a wrong code starts over: only what was added to the old cells counts.
                clean.drop(code.digits.length).take(PASSWORD_CODE_LENGTH)
            } else {
                clean.take(PASSWORD_CODE_LENGTH)
            }
        // The old error text stays until the next submit; only the red cells go.
        _state.update { it.copy(code = code.copy(digits = digits, stale = false, justResent = false)) }
        if (digits.length == PASSWORD_CODE_LENGTH) submitCode()
    }

    private fun submitCode() {
        val state = _state.value
        val code = state.code
        if (code.checking || code.digits.length != PASSWORD_CODE_LENGTH) return
        if (state.flow == PasswordFlow.FORGOT) {
            // The server checks this code together with the new password, so the next step comes first.
            _state.update { revalidate(it.copy(step = ChangePasswordStep.NEW_PASSWORD, fields = PasswordFields())) }
            return
        }
        _state.update { it.copy(code = code.copy(checking = true, problem = null, stale = false)) }
        viewModelScope.launch {
            when (val result = passwords.completeChange(code.digits, state.fields.new)) {
                is PasswordResult.Success -> finished()
                is PasswordResult.Failure -> codeFailed(result.error)
            }
        }
    }

    private fun completeForgot(state: ChangePasswordUiState) {
        _state.update { it.copy(busy = true, banner = null) }
        viewModelScope.launch {
            when (val result = passwords.completeForgot(state.code.digits, state.fields.new)) {
                is PasswordResult.Success -> finished()
                is PasswordResult.Failure -> forgotFailed(result.error, state.fields.new)
            }
        }
    }

    private fun forgotFailed(error: PasswordError, refusedPassword: String) {
        when (error) {
            PasswordError.WeakPassword -> {
                lastRefused = refusedPassword
                _state.update { revalidate(it.copy(busy = false)) }
            }

            PasswordError.CodeInvalid -> {
                // A wrong code is only found out here: back to the code step with the usual error.
                _state.update { it.copy(busy = false, step = ChangePasswordStep.CODE) }
                codeFailed(error)
            }

            else -> {
                formFailed(error)
            }
        }
    }

    private fun codeFailed(error: PasswordError) {
        if (error == PasswordError.WeakPassword) {
            // The password was refused after the code was accepted: back to the form to choose another one.
            timer?.cancel()
            lastRefused = _state.value.fields.new
            _state.update { revalidate(it.copy(step = ChangePasswordStep.FORM, code = CodeState())) }
            return
        }
        val problem = problemOf(error)
        _state.update {
            it.copy(
                code =
                    it.code.copy(
                        checking = false,
                        problem = problem,
                        stale = problem is CodeProblem.WrongCode,
                        digits = if (problem == CodeProblem.Dead) "" else it.code.digits,
                    ),
            )
        }
        if (problem is CodeProblem.Locked) scheduleUnlock(problem)
    }

    private fun problemOf(error: PasswordError): CodeProblem =
        when (error) {
            PasswordError.CodeInvalid -> {
                attemptsLeft = (attemptsLeft - 1).coerceAtLeast(0)
                if (attemptsLeft == 0) CodeProblem.Dead else CodeProblem.WrongCode(attemptsLeft)
            }

            PasswordError.Network -> {
                CodeProblem.Network
            }

            is PasswordError.RateLimited -> {
                lockedFor(error.retryAfterSeconds)
            }

            else -> {
                CodeProblem.Failed
            }
        }

    private fun waitSeconds(retryAfterSeconds: Long?): Long =
        (retryAfterSeconds ?: MAX_LOCK_WAIT_SECONDS).coerceIn(1L, MAX_LOCK_WAIT_SECONDS)

    private fun lockedFor(retryAfterSeconds: Long?): CodeProblem.Locked {
        val until = clock.nowMillis() + waitSeconds(retryAfterSeconds) * ONE_SECOND_MILLIS
        val time: LocalTime = Instant.fromEpochMilliseconds(until).toLocalDateTime(clock.timeZone()).time
        return CodeProblem.Locked(unlockAt = time, retryAfterSeconds = waitSeconds(retryAfterSeconds))
    }

    /** Entry opens again by itself when the server's lock is over. */
    private fun scheduleUnlock(locked: CodeProblem.Locked) {
        unlockJob?.cancel()
        unlockJob =
            viewModelScope.launch {
                delay(locked.retryAfterSeconds * ONE_SECOND_MILLIS)
                _state.update { state ->
                    if (state.code.problem == locked) state.copy(code = state.code.copy(problem = null)) else state
                }
            }
    }

    private fun resend() {
        val state = _state.value
        if (state.code.resendInSeconds > 0 || state.code.resending || state.code.checking) return
        _state.update { it.copy(code = it.code.copy(resending = true)) }
        viewModelScope.launch {
            val result = requestNewCode(state)
            // The user may have left the code step while the request was out; its answer no longer matters then.
            if (_state.value.step != ChangePasswordStep.CODE) {
                _state.update { it.copy(code = it.code.copy(resending = false)) }
                return@launch
            }
            when (result) {
                is PasswordResult.Success -> {
                    attemptsLeft = MAX_CODE_ATTEMPTS
                    unlockJob?.cancel()
                    _state.update { it.copy(code = CodeState(justResent = true)) }
                    startTimer(RESEND_COOLDOWN_SECONDS)
                }

                is PasswordResult.Failure -> {
                    resendFailed(result.error)
                }
            }
        }
    }

    private suspend fun requestNewCode(state: ChangePasswordUiState): PasswordResult<Unit> =
        if (state.flow == PasswordFlow.KNOWN) {
            passwords.startChange(state.fields.current)
        } else {
            passwords.startForgot()
        }

    private fun resendFailed(error: PasswordError) {
        val problem =
            when (error) {
                PasswordError.Network -> CodeProblem.Network
                is PasswordError.RateLimited -> lockedFor(error.retryAfterSeconds)
                else -> CodeProblem.Failed
            }
        _state.update { it.copy(code = it.code.copy(resending = false, problem = problem)) }
        if (problem is CodeProblem.Locked) {
            scheduleUnlock(problem)
            startTimer(problem.retryAfterSeconds.toInt())
        }
    }

    private fun startTimer(seconds: Int) {
        timer?.cancel()
        _state.update { it.copy(code = it.code.copy(resendInSeconds = seconds)) }
        timer =
            viewModelScope.launch {
                var left = seconds
                while (left > 0) {
                    delay(ONE_SECOND_MILLIS)
                    left--
                    _state.update { it.copy(code = it.code.copy(resendInSeconds = left)) }
                }
            }
    }

    // --- Leaving ------------------------------------------------------------------------------------------------

    private fun back() {
        val state = _state.value
        // A request is out: leaving now would lose its answer; the button is busy anyway.
        if (state.busy || state.code.checking || state.code.resending) return
        when (state.step) {
            ChangePasswordStep.FORM -> {
                leave()
            }

            ChangePasswordStep.CODE -> {
                timer?.cancel()
                unlockJob?.cancel()
                _state.update {
                    revalidate(it.copy(step = ChangePasswordStep.FORM, flow = PasswordFlow.KNOWN, code = CodeState()))
                }
            }

            ChangePasswordStep.NEW_PASSWORD -> {
                _state.update { it.copy(leaveDialog = true) }
            }
        }
    }

    private fun leave() {
        clearSecrets()
        effectChannel.trySend(ChangePasswordEffect.Leave)
    }

    private fun finished() {
        clearSecrets()
        messages.post(UserMessage.PasswordChanged)
        _state.update { ChangePasswordUiState(maskedEmail = it.maskedEmail, busy = false) }
        effectChannel.trySend(ChangePasswordEffect.Finished)
    }

    private fun clearSecrets() {
        timer?.cancel()
        unlockJob?.cancel()
        lastRefused = null
    }
}

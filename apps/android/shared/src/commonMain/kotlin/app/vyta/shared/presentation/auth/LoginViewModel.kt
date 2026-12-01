package app.vyta.shared.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.AuthValidation
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What went wrong with the sign-in request itself (not with a field). */
enum class LoginFailure { INVALID_CREDENTIALS, DISABLED, NETWORK, UNKNOWN }

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val emailError: EmailError? = null,
    val passwordEmpty: Boolean = false,
    val failure: LoginFailure? = null,
    val busy: Boolean = false,
    /** Too many attempts: sign-in is closed for this many more seconds (0 when open). */
    val lockSecondsLeft: Int = 0,
    /** Wrong-credentials answers in a row since the last success or other outcome; typing does not reset it. */
    val invalidAttempts: Int = 0,
) {
    /** From the second miss the screen points at the "show password" eye: a typo is the likeliest cause. */
    val showPasswordHint: Boolean
        get() = invalidAttempts >= HINT_AFTER_ATTEMPTS && lockSecondsLeft == 0

    // Credentials never reach a log through the state.
    override fun toString() =
        "LoginUiState(failure=$failure, busy=$busy, lockSecondsLeft=$lockSecondsLeft, attempts=$invalidAttempts)"

    companion object {
        const val HINT_AFTER_ATTEMPTS = 2
    }
}

sealed interface LoginEvent {
    data class EmailChanged(
        val text: String,
    ) : LoginEvent

    data class PasswordChanged(
        val text: String,
    ) : LoginEvent

    data object Submit : LoginEvent
}

/**
 * Sign-in form. A success needs no navigation: the session switches the app graph by itself. The rate-limit
 * countdown comes from the server's `Retry-After` (a quarter of an hour when it is missing).
 */
class LoginViewModel(
    private val auth: AuthRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = mutableState.asStateFlow()
    private var countdown: Job? = null

    fun onEvent(event: LoginEvent) {
        when (event) {
            is LoginEvent.EmailChanged -> {
                mutableState.update { it.copy(email = event.text, emailError = null) }
            }

            is LoginEvent.PasswordChanged -> {
                // The wrong-credentials message is about the text that was sent: editing it takes the message away,
                // but the number of misses stays (the hint after the second one is for exactly this retyping).
                mutableState.update {
                    it.copy(
                        password = event.text,
                        passwordEmpty = false,
                        failure = it.failure.takeUnless { failure -> failure == LoginFailure.INVALID_CREDENTIALS },
                    )
                }
            }

            LoginEvent.Submit -> {
                submit()
            }
        }
    }

    private fun submit() {
        val current = mutableState.value
        if (current.busy || current.lockSecondsLeft > 0) return
        val mail = AuthValidation.normalizeEmail(current.email)
        val emailError =
            when {
                mail.isEmpty() -> EmailError.EMPTY
                !AuthValidation.isValidEmail(mail) -> EmailError.INVALID
                else -> null
            }
        val passwordEmpty = current.password.isEmpty()
        if (emailError != null || passwordEmpty) {
            mutableState.update { it.copy(emailError = emailError, passwordEmpty = passwordEmpty, failure = null) }
            return
        }
        mutableState.update { it.copy(busy = true, failure = null) }
        viewModelScope.launch {
            when (val result = auth.login(current.email, current.password)) {
                is AuthResult.Success -> mutableState.update { it.copy(busy = false, invalidAttempts = 0) }
                is AuthResult.Failure -> onFailure(result.error)
            }
        }
    }

    private fun onFailure(error: AuthError) {
        if (error is AuthError.RateLimited) {
            mutableState.update { it.copy(busy = false) }
            startCountdown((error.retryAfterSeconds ?: DEFAULT_LOCK_SECONDS).toInt())
            return
        }
        val failure =
            when (error) {
                AuthError.InvalidCredentials -> LoginFailure.INVALID_CREDENTIALS
                AuthError.AccountDisabled -> LoginFailure.DISABLED
                AuthError.Network -> LoginFailure.NETWORK
                else -> LoginFailure.UNKNOWN
            }
        mutableState.update {
            val misses = if (failure == LoginFailure.INVALID_CREDENTIALS) it.invalidAttempts + 1 else 0
            it.copy(busy = false, failure = failure, invalidAttempts = misses)
        }
    }

    private fun startCountdown(seconds: Int) {
        countdown?.cancel()
        mutableState.update { it.copy(lockSecondsLeft = seconds) }
        countdown =
            viewModelScope.launch {
                while (mutableState.value.lockSecondsLeft > 0) {
                    delay(ONE_SECOND_MILLIS)
                    mutableState.update { it.copy(lockSecondsLeft = (it.lockSecondsLeft - 1).coerceAtLeast(0)) }
                }
            }
    }

    private companion object {
        const val DEFAULT_LOCK_SECONDS = 900L
        const val ONE_SECOND_MILLIS = 1_000L
    }
}

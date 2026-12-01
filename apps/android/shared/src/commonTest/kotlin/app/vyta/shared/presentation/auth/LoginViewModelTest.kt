@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation.auth

import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.testUser
import app.vyta.shared.presentation.runVmTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoginViewModelTest {
    private val auth = FakeAuthRepository()

    private fun LoginViewModel.fill() {
        onEvent(LoginEvent.EmailChanged("me@mail.ru"))
        onEvent(LoginEvent.PasswordChanged("secret-pass"))
    }

    @Test
    fun emptyFieldsAreReportedWithoutANetworkCall() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(EmailError.EMPTY, vm.state.value.emailError)
            assertTrue(vm.state.value.passwordEmpty)
            vm.onEvent(LoginEvent.EmailChanged("bad"))
            vm.onEvent(LoginEvent.Submit)
            assertEquals(EmailError.INVALID, vm.state.value.emailError)
            assertTrue(auth.calls.isEmpty())
        }

    @Test
    fun aSuccessfulSignInSendsTheCredentials() =
        runVmTest {
            auth.loginResult = AuthResult.Success(testUser)
            val vm = LoginViewModel(auth)
            vm.fill()
            vm.onEvent(LoginEvent.Submit)
            assertEquals(listOf("login(me@mail.ru)"), auth.calls)
            assertEquals("secret-pass", auth.lastPassword)
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun wrongCredentialsAndNetworkFailuresAreTypedAndKeepTheFields() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.fill()
            auth.loginResult = AuthResult.Failure(AuthError.InvalidCredentials)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(LoginFailure.INVALID_CREDENTIALS, vm.state.value.failure)
            auth.loginResult = AuthResult.Failure(AuthError.Network)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(LoginFailure.NETWORK, vm.state.value.failure)
            assertEquals("me@mail.ru", vm.state.value.email)
            assertEquals("secret-pass", vm.state.value.password)
            auth.loginResult = AuthResult.Success(testUser)
            vm.onEvent(LoginEvent.Submit)
            assertNull(vm.state.value.failure)
        }

    @Test
    fun aRateLimitClosesTheFormUntilTheCountdownEnds() =
        runVmTest {
            auth.loginResult = AuthResult.Failure(AuthError.RateLimited(3))
            val vm = LoginViewModel(auth)
            vm.fill()
            vm.onEvent(LoginEvent.Submit)
            assertEquals(3, vm.state.value.lockSecondsLeft)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(1, auth.calls.size)

            advanceTimeBy(3_001)
            assertEquals(0, vm.state.value.lockSecondsLeft)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(2, auth.calls.size)
        }

    @Test
    fun aRateLimitWithoutRetryAfterLastsAQuarterOfAnHour() =
        runVmTest {
            auth.loginResult = AuthResult.Failure(AuthError.RateLimited(null))
            val vm = LoginViewModel(auth)
            vm.fill()
            vm.onEvent(LoginEvent.Submit)
            assertEquals(900, vm.state.value.lockSecondsLeft)
        }

    @Test
    fun theEmailFromPasswordRecoveryIsPrefilled() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.onEvent(LoginEvent.EmailChanged("me@mail.ru"))
            assertEquals("me@mail.ru", vm.state.value.email)
        }

    @Test
    fun theSecondWrongPasswordShowsTheEyeHintAndRetypingKeepsTheCount() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.fill()
            auth.loginResult = AuthResult.Failure(AuthError.InvalidCredentials)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(1, vm.state.value.invalidAttempts)
            assertFalse(vm.state.value.showPasswordHint)

            // Editing the password takes the message away but the miss stays counted.
            vm.onEvent(LoginEvent.PasswordChanged("another-pass"))
            assertNull(vm.state.value.failure)
            assertEquals(1, vm.state.value.invalidAttempts)

            vm.onEvent(LoginEvent.Submit)
            assertEquals(2, vm.state.value.invalidAttempts)
            assertTrue(vm.state.value.showPasswordHint)
        }

    @Test
    fun otherOutcomesResetTheMissCount() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.fill()
            auth.loginResult = AuthResult.Failure(AuthError.InvalidCredentials)
            vm.onEvent(LoginEvent.Submit)
            vm.onEvent(LoginEvent.Submit)
            auth.loginResult = AuthResult.Failure(AuthError.Network)
            vm.onEvent(LoginEvent.Submit)
            assertEquals(0, vm.state.value.invalidAttempts)
            assertFalse(vm.state.value.showPasswordHint)
        }

    @Test
    fun theHintIsHiddenWhileSignInIsLocked() =
        runVmTest {
            val vm = LoginViewModel(auth)
            vm.fill()
            auth.loginResult = AuthResult.Failure(AuthError.InvalidCredentials)
            vm.onEvent(LoginEvent.Submit)
            vm.onEvent(LoginEvent.Submit)
            auth.loginResult = AuthResult.Failure(AuthError.RateLimited(300))
            vm.onEvent(LoginEvent.Submit)
            assertEquals(300, vm.state.value.lockSecondsLeft)
            assertFalse(vm.state.value.showPasswordHint)
        }
}

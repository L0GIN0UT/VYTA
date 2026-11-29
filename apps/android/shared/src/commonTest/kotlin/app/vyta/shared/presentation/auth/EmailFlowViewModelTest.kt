@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation.auth

import app.cash.turbine.test
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.VerifiedToken
import app.vyta.shared.auth.testUser
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.runVmTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmailFlowViewModelTest {
    private val auth = FakeAuthRepository()
    private val clock = ManualClock()
    private val invite = "ABCD-EFGH-JKMN"
    private val token = VerifiedToken("tok", 600)

    private fun register() = EmailFlowViewModel(EmailFlowKind.REGISTER, auth, clock)

    private fun reset() = EmailFlowViewModel(EmailFlowKind.RESET, auth, clock)

    private fun EmailFlowViewModel.fillStart(email: String = "me@mail.ru") {
        onEvent(EmailFlowEvent.InviteChanged(invite))
        onEvent(EmailFlowEvent.EmailChanged(email))
    }

    /** Registration up to the code step with a sent code. */
    private fun EmailFlowViewModel.toCodeStep() {
        auth.registerStartResult = AuthResult.Success(Unit)
        fillStart()
        onEvent(EmailFlowEvent.SubmitStart)
    }

    private val EmailFlowViewModel.current get() = state.value

    // --- start step ---------------------------------------------------------------------------------------------

    @Test
    fun theInviteIsKeptRawWithoutSeparators() =
        runVmTest {
            val vm = register()
            vm.onEvent(EmailFlowEvent.InviteChanged("abcd efgh-jkmnzz"))
            assertEquals("ABCDEFGHJKMN", vm.current.start.invite)
            vm.onEvent(EmailFlowEvent.InviteChanged("abcdef"))
            assertEquals("ABCDEF", vm.current.start.invite)
        }

    @Test
    fun anEmptyOrShortFormShowsFieldErrorsAndSendsNothing() =
        runVmTest {
            val vm = register()
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(InviteError.INCOMPLETE, vm.current.start.inviteError)
            assertEquals(EmailError.EMPTY, vm.current.start.emailError)
            vm.onEvent(EmailFlowEvent.InviteChanged("abcd"))
            assertNull(vm.current.start.inviteError)
            vm.onEvent(EmailFlowEvent.EmailChanged("not-an-email"))
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(EmailError.INVALID, vm.current.start.emailError)
            assertTrue(auth.calls.isEmpty())
            assertEquals(EmailFlowStep.START, vm.current.step)
        }

    @Test
    fun theResetFlowAsksOnlyForTheEmail() =
        runVmTest {
            auth.passwordForgotResult = AuthResult.Success(Unit)
            val vm = reset()
            vm.onEvent(EmailFlowEvent.EmailChanged("me@mail.ru"))
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(listOf("passwordForgot(me@mail.ru)"), auth.calls)
            assertEquals(EmailFlowStep.CODE, vm.current.step)
        }

    @Test
    fun aSentCodeMovesToTheCodeStepAndStartsTheResendTimer() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            assertEquals(listOf("registerStart(ABCDEFGHJKMN,me@mail.ru)"), auth.calls)
            assertEquals(EmailFlowStep.CODE, vm.current.step)
            assertEquals("me@mail.ru", vm.current.sentTo)
            assertEquals(60, vm.current.code.resendSecondsLeft)
        }

    @Test
    fun theServerRefusingTheInviteIsAFieldError() =
        runVmTest {
            auth.registerStartResult = AuthResult.Failure(AuthError.InviteInvalid)
            val vm = register()
            vm.fillStart()
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(InviteError.INVALID, vm.current.start.inviteError)
            assertEquals(EmailFlowStep.START, vm.current.step)
            assertFalse(vm.current.start.busy)
        }

    @Test
    fun aNetworkFailureKeepsTheFormAndOffersARetry() =
        runVmTest {
            auth.registerStartResult = AuthResult.Failure(AuthError.Network)
            val vm = register()
            vm.fillStart()
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(StartBanner.Network, vm.current.start.banner)
            assertEquals("ABCDEFGHJKMN", vm.current.start.invite)
            assertEquals("me@mail.ru", vm.current.start.email)

            auth.registerStartResult = AuthResult.Success(Unit)
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertNull(vm.current.start.banner)
            assertEquals(EmailFlowStep.CODE, vm.current.step)
        }

    // --- code step ----------------------------------------------------------------------------------------------

    @Test
    fun pastingTextKeepsOnlyTheFirstSixDigits() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            vm.onEvent(EmailFlowEvent.CodeChanged("12 34-5"))
            assertEquals("12345", vm.current.code.digits)
            assertTrue(auth.calls.none { it.startsWith("registerVerify") })
        }

    @Test
    fun theSixthDigitSubmitsAutomaticallyAndTheTokenOpensThePasswordStep() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.CodeChanged("code: 123456 (15 min)"))
            assertEquals("registerVerify(me@mail.ru,123456)", auth.calls.last())
            assertEquals(EmailFlowStep.PASSWORD, vm.current.step)
        }

    @Test
    fun aWrongCodeSpendsAnAttemptKeepsTheDigitsAndClearsOnTheFirstKeystroke() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            assertEquals(CodeProblem.WRONG, vm.current.code.problem)
            assertEquals(4, vm.current.code.attemptsLeft)
            assertEquals("111111", vm.current.code.digits)

            vm.onEvent(EmailFlowEvent.CodeChanged("1111112"))
            assertEquals("2", vm.current.code.digits)
            assertEquals(CodeProblem.NONE, vm.current.code.problem)
            assertEquals(4, vm.current.code.attemptsLeft)
        }

    @Test
    fun deletingAfterAWrongCodeClearsTheWholeField() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            vm.onEvent(EmailFlowEvent.CodeChanged("11111"))
            assertEquals("", vm.current.code.digits)
            assertEquals(CodeProblem.NONE, vm.current.code.problem)
        }

    @Test
    fun theFifthWrongCodeKillsTheCodeAndOnlyANewOneHelps() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            repeat(5) {
                vm.onEvent(EmailFlowEvent.CodeChanged("000000"))
                vm.onEvent(EmailFlowEvent.CodeChanged("")) // clears the wrong code
            }
            // The last wrong code was cleared again by the second event; type it once more to see the final state.
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            assertEquals(CodeProblem.DEAD, vm.current.code.problem)
            assertEquals(0, vm.current.code.attemptsLeft)
            val verifyCalls = auth.calls.count { it.startsWith("registerVerify") }
            vm.onEvent(EmailFlowEvent.SubmitCode)
            assertEquals(verifyCalls, auth.calls.count { it.startsWith("registerVerify") })
        }

    @Test
    fun aRateLimitLocksTheCodeUntilTheTimeTheServerNamed() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.RateLimited(3_600))
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals(CodeProblem.LOCKED, vm.current.code.problem)
            assertEquals(clock.millis + 3_600_000, vm.current.code.lockedUntilMillis)
        }

    @Test
    fun aLockWithoutRetryAfterDefaultsToAnHour() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.RateLimited(null))
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals(clock.millis + 3_600_000, vm.current.code.lockedUntilMillis)
        }

    @Test
    fun aNetworkFailureDoesNotSpendAnAttemptAndRetryUsesTheSameDigits() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.Network)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals(CodeProblem.NETWORK, vm.current.code.problem)
            assertEquals(5, vm.current.code.attemptsLeft)
            assertEquals("123456", vm.current.code.digits)

            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.SubmitCode)
            assertEquals(EmailFlowStep.PASSWORD, vm.current.step)
        }

    @Test
    fun aCodeOlderThanItsLifetimeIsExpiredNotWrong() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            clock.millis += 16 * 60_000
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals(CodeProblem.EXPIRED, vm.current.code.problem)
            assertEquals(5, vm.current.code.attemptsLeft)
        }

    @Test
    fun theResendTimerCountsDownEachSecondAndResendIsRefusedBeforeItEnds() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(1_001)
            assertEquals(59, vm.current.code.resendSecondsLeft)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(1, auth.calls.count { it.startsWith("registerStart") })

            advanceTimeBy(59_001)
            assertEquals(0, vm.current.code.resendSecondsLeft)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(2, auth.calls.count { it.startsWith("registerStart") })
        }

    @Test
    fun resendingClearsTheFieldRestartsTheTimerAndKeepsTheSpentAttempts() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            advanceTimeBy(60_001)

            vm.onEvent(EmailFlowEvent.Resend)
            val code = vm.current.code
            assertEquals("", code.digits)
            assertEquals(CodeProblem.NONE, code.problem)
            assertEquals(4, code.attemptsLeft)
            assertEquals(60, code.resendSecondsLeft)
            assertTrue(code.resent)

            vm.onEvent(EmailFlowEvent.CodeChanged("1"))
            assertFalse(vm.current.code.resent)
        }

    @Test
    fun aFailedResendKeepsTheTimerOpenAndSaysSo() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(60_001)
            auth.registerStartResult = AuthResult.Failure(AuthError.Network)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(CodeProblem.RESEND_NETWORK, vm.current.code.problem)
            assertEquals(0, vm.current.code.resendSecondsLeft)
        }

    @Test
    fun aServerCooldownOnResendSetsTheTimer() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(60_001)
            auth.registerStartResult = AuthResult.Failure(AuthError.CodeCooldown(45))
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(45, vm.current.code.resendSecondsLeft)
            assertEquals(CodeProblem.NONE, vm.current.code.problem)
        }

    @Test
    fun changingTheEmailReturnsToTheFirstStepWithTheValuesKept() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            vm.onEvent(EmailFlowEvent.ChangeEmail)
            assertEquals(EmailFlowStep.START, vm.current.step)
            assertEquals("me@mail.ru", vm.current.start.email)
            assertEquals("ABCDEFGHJKMN", vm.current.start.invite)
        }

    @Test
    fun backOnTheCodeStepGoesToTheFirstStepAndBackThereClosesTheFlow() =
        runVmTest {
            val vm = register()
            vm.effects.test {
                vm.toCodeStep()
                vm.onEvent(EmailFlowEvent.Back)
                assertEquals(EmailFlowStep.START, vm.current.step)
                expectNoEvents()
                vm.onEvent(EmailFlowEvent.Back)
                assertEquals(EmailFlowEffect.Close, awaitItem())
            }
        }

    // --- password step ------------------------------------------------------------------------------------------

    private fun EmailFlowViewModel.toPasswordStep() {
        toCodeStep()
        auth.registerVerifyResult = AuthResult.Success(token)
        onEvent(EmailFlowEvent.CodeChanged("123456"))
    }

    @Test
    fun theButtonExplainsWhyItIsDisabled() =
        runVmTest {
            val vm = register()
            vm.toPasswordStep()
            assertEquals(PasswordBlock.TOO_SHORT, vm.current.password.block)
            vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
            assertEquals(PasswordBlock.REPEAT_EMPTY, vm.current.password.block)
            vm.onEvent(EmailFlowEvent.RepeatChanged("longenough"))
            assertEquals(PasswordBlock.MISMATCH, vm.current.password.block)
            assertTrue(vm.current.password.mismatch)
            vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
            assertNull(vm.current.password.block)
        }

    @Test
    fun anInvalidPasswordIsNeverSent() =
        runVmTest {
            val vm = register()
            vm.toPasswordStep()
            vm.onEvent(EmailFlowEvent.PasswordChanged("short"))
            vm.onEvent(EmailFlowEvent.RepeatChanged("short"))
            vm.onEvent(EmailFlowEvent.SubmitPassword)
            assertTrue(auth.calls.none { it == "registerComplete" })
        }

    @Test
    fun registrationCreatesTheAccountWithTheChosenPassword() =
        runVmTest {
            val vm = register()
            vm.toPasswordStep()
            auth.registerCompleteResult = AuthResult.Success(testUser)
            vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.SubmitPassword)
            assertEquals("registerComplete", auth.calls.last())
            assertEquals("longenough1", auth.lastPassword)
        }

    @Test
    fun theServerCallingThePasswordWeakIsShownOnTheField() =
        runVmTest {
            val vm = register()
            vm.toPasswordStep()
            auth.registerCompleteResult = AuthResult.Failure(AuthError.WeakPassword)
            vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.SubmitPassword)
            assertEquals(PasswordError.WEAK, vm.current.password.error)
            vm.onEvent(EmailFlowEvent.PasswordChanged("longenough2"))
            assertNull(vm.current.password.error)
        }

    @Test
    fun anExpiredTokenOffersToStartOver() =
        runVmTest {
            val vm = register()
            vm.toPasswordStep()
            auth.registerCompleteResult = AuthResult.Failure(AuthError.FlowTokenInvalid)
            vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
            vm.onEvent(EmailFlowEvent.SubmitPassword)
            assertEquals(PasswordError.TOKEN_EXPIRED, vm.current.password.error)

            vm.onEvent(EmailFlowEvent.RestartFlow)
            assertEquals(EmailFlowStep.START, vm.current.step)
            assertEquals("", vm.current.password.password)
        }

    @Test
    fun leavingThePasswordStepAsksForConfirmation() =
        runVmTest {
            val vm = register()
            vm.effects.test {
                vm.toPasswordStep()
                vm.onEvent(EmailFlowEvent.Back)
                assertTrue(vm.current.leaveDialog)
                vm.onEvent(EmailFlowEvent.DismissLeave)
                assertFalse(vm.current.leaveDialog)
                vm.onEvent(EmailFlowEvent.Back)
                vm.onEvent(EmailFlowEvent.ConfirmLeave)
                assertEquals(EmailFlowEffect.Close, awaitItem())
            }
        }

    @Test
    fun resettingThePasswordEndsOnTheDoneStepAndOffersSignIn() =
        runVmTest {
            auth.passwordForgotResult = AuthResult.Success(Unit)
            auth.passwordVerifyResult = AuthResult.Success(token)
            auth.passwordResetResult = AuthResult.Success(Unit)
            val vm = reset()
            vm.effects.test {
                vm.onEvent(EmailFlowEvent.EmailChanged("Me@Mail.ru"))
                vm.onEvent(EmailFlowEvent.SubmitStart)
                vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
                assertEquals(EmailFlowStep.PASSWORD, vm.current.step)
                vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
                vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
                vm.onEvent(EmailFlowEvent.SubmitPassword)
                assertEquals(EmailFlowStep.DONE, vm.current.step)
                assertEquals("passwordReset", auth.calls.last())
                vm.onEvent(EmailFlowEvent.GoToLogin)
                assertEquals(EmailFlowEffect.ToLogin("me@mail.ru"), awaitItem())
            }
        }
}

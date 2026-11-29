@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation.auth

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.vyta.shared.auth.AuthError
import app.vyta.shared.auth.AuthResult
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.VerifiedToken
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.runVmTest
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Races, resend rules and persistence of [EmailFlowViewModel] found by the judge round. */
class EmailFlowRegressionTest {
    private val auth = FakeAuthRepository()
    private val clock = ManualClock()
    private val token = VerifiedToken("tok", 600)

    private fun register(handle: SavedStateHandle = SavedStateHandle()) =
        EmailFlowViewModel(EmailFlowKind.REGISTER, auth, clock, handle)

    private val EmailFlowViewModel.current get() = state.value

    private fun EmailFlowViewModel.fillStart() {
        onEvent(EmailFlowEvent.InviteChanged("ABCD-EFGH-JKMN"))
        onEvent(EmailFlowEvent.EmailChanged("me@mail.ru"))
    }

    private fun EmailFlowViewModel.toCodeStep() {
        auth.registerStartResult = AuthResult.Success(Unit)
        fillStart()
        onEvent(EmailFlowEvent.SubmitStart)
    }

    @Test
    fun aLateVerifyAnswerAfterLeavingTheCodeStepIsIgnored() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            val gate = CompletableDeferred<Unit>()
            auth.registerVerifyGate = gate
            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            vm.onEvent(EmailFlowEvent.ChangeEmail)
            gate.complete(Unit)
            assertEquals(EmailFlowStep.START, vm.current.step)
        }

    @Test
    fun twoQuickResendsSendOneRequest() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(60_001)
            val gate = CompletableDeferred<Unit>()
            auth.registerStartGate = gate
            vm.onEvent(EmailFlowEvent.Resend)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(2, auth.calls.count { it.startsWith("registerStart") })
            assertTrue(vm.current.code.resending)
            gate.complete(Unit)
            assertFalse(vm.current.code.resending)
        }

    @Test
    fun aRateLimitedResendStartsTheCooldownFromRetryAfterOrSixtySeconds() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(60_001)
            auth.registerStartResult = AuthResult.Failure(AuthError.RateLimited(120))
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(120, vm.current.code.resendSecondsLeft)
            assertEquals(CodeProblem.NONE, vm.current.code.problem)
            advanceTimeBy(120_001)
            auth.registerStartResult = AuthResult.Failure(AuthError.RateLimited(null))
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(60, vm.current.code.resendSecondsLeft)
        }

    @Test
    fun aRateLimitedStartShowsTheCooldownBanner() =
        runVmTest {
            auth.registerStartResult = AuthResult.Failure(AuthError.RateLimited(45))
            val vm = register()
            vm.fillStart()
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(StartBanner.Cooldown(45), vm.current.start.banner)
            assertEquals(EmailFlowStep.START, vm.current.step)
        }

    @Test
    fun theLockLiftsByItselfWhenItsTimeComes() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.RateLimited(60))
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals(CodeProblem.LOCKED, vm.current.code.problem)
            advanceTimeBy(60_001)
            assertEquals(CodeProblem.NONE, vm.current.code.problem)
            assertEquals("", vm.current.code.digits)
        }

    @Test
    fun aFailedResendNextToADeadCodeKeepsTheFieldClosed() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            repeat(5) {
                vm.onEvent(EmailFlowEvent.CodeChanged("000000"))
                vm.onEvent(EmailFlowEvent.CodeChanged(""))
            }
            advanceTimeBy(60_001)
            auth.registerStartResult = AuthResult.Failure(AuthError.Network)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(CodeProblem.DEAD, vm.current.code.problem)
            assertTrue(vm.current.code.resendFailed)
        }

    @Test
    fun anExpiredCodeIsNeverSentAgainByTheNextKeystroke() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            clock.millis += 16 * 60_000
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            val verifies = auth.calls.count { it.startsWith("registerVerify") }
            vm.onEvent(EmailFlowEvent.CodeChanged("1234567"))
            assertEquals("7", vm.current.code.digits)
            assertEquals(verifies, auth.calls.count { it.startsWith("registerVerify") })
        }

    @Test
    fun theAddressCapturedAtSubmitIsUsedForVerifyEvenIfTheFieldChangesLater() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            vm.onEvent(EmailFlowEvent.EmailChanged("other@mail.ru"))
            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals("registerVerify(me@mail.ru,123456)", auth.calls.last())
        }

    @Test
    fun registrationResumesAtTheFirstStepWithTheAddressButWithoutTheSecretInvite() =
        runVmTest {
            val handle = SavedStateHandle()
            val first = register(handle)
            first.toCodeStep()

            val second = register(handle)

            assertEquals(EmailFlowStep.START, second.current.step)
            assertEquals("me@mail.ru", second.current.start.email)
            assertEquals("", second.current.start.invite)
            assertFalse("ABCDEFGHJKMN" in handle.keys().joinToString { "${handle.get<Any>(it)}" })
        }

    @Test
    fun recoveryResumesAtTheCodeStepAfterProcessDeath() =
        runVmTest {
            val handle = SavedStateHandle()
            auth.passwordForgotResult = AuthResult.Success(Unit)
            val first = EmailFlowViewModel(EmailFlowKind.RESET, auth, clock, handle)
            first.onEvent(EmailFlowEvent.EmailChanged("me@mail.ru"))
            first.onEvent(EmailFlowEvent.SubmitStart)

            val second = EmailFlowViewModel(EmailFlowKind.RESET, auth, clock, handle)

            assertEquals(EmailFlowStep.CODE, second.current.step)
            assertEquals("me@mail.ru", second.current.sentTo)
            assertEquals("", second.current.code.digits)
        }

    @Test
    fun aBrokenDraftIsDiscardedAndLoggedByClassNameOnly() =
        runVmTest {
            val handle = SavedStateHandle()
            handle["email_flow_draft"] = "{not json"
            val warnings = mutableListOf<String>()
            val logger =
                object : SyncLogger {
                    override fun warn(message: String) {
                        warnings += message
                    }
                }

            val vm = EmailFlowViewModel(EmailFlowKind.REGISTER, auth, clock, handle, logger)

            assertEquals(EmailFlowStep.START, vm.current.step)
            assertEquals(1, warnings.size)
            assertFalse("not json" in warnings.single())
        }

    @Test
    fun typingWhileANewCodeIsBeingRequestedIsRefused() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            advanceTimeBy(60_001)
            val gate = CompletableDeferred<Unit>()
            auth.registerStartGate = gate
            vm.onEvent(EmailFlowEvent.Resend)
            vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
            assertEquals("", vm.current.code.digits)
            assertTrue(auth.calls.none { it.startsWith("registerVerify") })
            gate.complete(Unit)
            assertFalse(vm.current.code.resending)
            vm.onEvent(EmailFlowEvent.CodeChanged("1"))
            assertEquals("1", vm.current.code.digits)
        }

    @Test
    fun anInsertionAroundAnOutdatedCodeKeepsOnlyTheNewDigits() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            vm.onEvent(EmailFlowEvent.CodeChanged("2111111"))
            assertEquals("2", vm.current.code.digits)
        }

    @Test
    fun aPasteOverTheWholeOutdatedCodeReplacesIt() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.CodeChanged("654321"))
            assertEquals("registerVerify(me@mail.ru,654321)", auth.calls.last())
        }

    @Test
    fun nothingSecretIsWrittenToTheSavedHandle() =
        runVmTest {
            val handle = SavedStateHandle()
            val vm = register(handle)
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Success(token)
            vm.onEvent(EmailFlowEvent.CodeChanged("654321"))
            vm.onEvent(EmailFlowEvent.PasswordChanged("super-secret-password"))
            val stored = handle.keys().joinToString { "$it=${handle.get<Any>(it)}" }
            assertFalse("654321" in stored)
            assertFalse("super-secret-password" in stored)
            assertFalse("tok" in stored)
        }

    @Test
    fun theUiStateNeverPrintsCredentials() {
        val state =
            EmailFlowUiState(
                EmailFlowKind.REGISTER,
                code = CodeState(digits = "654321"),
                password = PasswordState(password = "super-secret-password", repeat = "super-secret-password"),
            )
        val text = state.toString() + LoginUiState(password = "super-secret-password").toString()
        assertFalse("654321" in text)
        assertFalse("super-secret-password" in text)
    }

    @Test
    fun theSystemBackOnTheDoneStepKeepsTheAddressForSignIn() =
        runVmTest {
            auth.passwordForgotResult = AuthResult.Success(Unit)
            auth.passwordVerifyResult = AuthResult.Success(token)
            auth.passwordResetResult = AuthResult.Success(Unit)
            val vm = EmailFlowViewModel(EmailFlowKind.RESET, auth, clock)
            vm.effects.test {
                vm.onEvent(EmailFlowEvent.EmailChanged("me@mail.ru"))
                vm.onEvent(EmailFlowEvent.SubmitStart)
                vm.onEvent(EmailFlowEvent.CodeChanged("123456"))
                vm.onEvent(EmailFlowEvent.PasswordChanged("longenough1"))
                vm.onEvent(EmailFlowEvent.RepeatChanged("longenough1"))
                vm.onEvent(EmailFlowEvent.SubmitPassword)
                vm.onEvent(EmailFlowEvent.Back)
                assertEquals(EmailFlowEffect.ToLogin("me@mail.ru"), awaitItem())
            }
        }

    @Test
    fun aRateLimitedForgotRequestShowsTheCooldownBanner() =
        runVmTest {
            auth.passwordForgotResult = AuthResult.Failure(AuthError.RateLimited(30))
            val vm = EmailFlowViewModel(EmailFlowKind.RESET, auth, clock)
            vm.onEvent(EmailFlowEvent.EmailChanged("me@mail.ru"))
            vm.onEvent(EmailFlowEvent.SubmitStart)
            assertEquals(StartBanner.Cooldown(30), vm.current.start.banner)
        }

    @Test
    fun aSelectionTypedOverPartOfAnOutdatedCodeMixesNothing() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            val verifies = auth.calls.count { it.startsWith("registerVerify") }
            vm.onEvent(EmailFlowEvent.CodeChanged("111222"))
            assertEquals("", vm.current.code.digits)
            assertEquals(verifies, auth.calls.count { it.startsWith("registerVerify") })
        }

    @Test
    fun aPlainResendKeepsTheSpentAttempts() =
        runVmTest {
            val vm = register()
            vm.toCodeStep()
            auth.registerVerifyResult = AuthResult.Failure(AuthError.CodeInvalid)
            vm.onEvent(EmailFlowEvent.CodeChanged("111111"))
            advanceTimeBy(60_001)
            vm.onEvent(EmailFlowEvent.Resend)
            assertEquals(4, vm.current.code.attemptsLeft)
        }
}

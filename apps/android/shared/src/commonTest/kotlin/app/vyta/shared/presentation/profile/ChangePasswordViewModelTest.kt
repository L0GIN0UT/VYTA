package app.vyta.shared.presentation.profile

import app.cash.turbine.test
import app.vyta.shared.account.AccountPasswordRepository
import app.vyta.shared.account.PasswordError
import app.vyta.shared.account.PasswordResult
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.auth.testUser
import app.vyta.shared.common.MutableClock
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.installTestMain
import app.vyta.shared.presentation.removeTestMain
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePasswords : AccountPasswordRepository {
    val calls = mutableListOf<String>()
    var start: PasswordResult<Unit> = PasswordResult.Success(Unit)
    var complete: PasswordResult<Unit> = PasswordResult.Success(Unit)
    var forgotStart: PasswordResult<Unit> = PasswordResult.Success(Unit)
    var completeForgot: PasswordResult<Unit> = PasswordResult.Success(Unit)

    /** Holds the next start request open, like a slow network. */
    var startGate: CompletableDeferred<Unit>? = null

    override suspend fun startChange(currentPassword: String): PasswordResult<Unit> {
        calls += "start:$currentPassword"
        startGate?.await()
        return start
    }

    override suspend fun completeChange(code: String, newPassword: String): PasswordResult<Unit> {
        calls += "complete:$code:$newPassword"
        return complete
    }

    override suspend fun startForgot(): PasswordResult<Unit> {
        calls += "forgotStart"
        return forgotStart
    }

    override suspend fun completeForgot(code: String, newPassword: String): PasswordResult<Unit> {
        calls += "completeForgot:$code:$newPassword"
        return completeForgot
    }
}

private fun failure(error: PasswordError) = PasswordResult.Failure(error)

class ChangePasswordViewModelTest {
    private val passwords = FakePasswords()
    private val auth = FakeAuthRepository().also { it.state.value = SessionState.SignedIn(testUser) }
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )
    private val old = "Pelikan2026"
    private val new = "Kestrel-2027-lake"

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private val clock = MutableClock()

    private fun viewModel() = ChangePasswordViewModel(passwords, auth, messages, clock)

    private fun ChangePasswordViewModel.fillForm(current: String = old, newPassword: String = new) {
        onEvent(ChangePasswordEvent.CurrentChanged(current))
        onEvent(ChangePasswordEvent.NewChanged(newPassword))
        onEvent(ChangePasswordEvent.RepeatChanged(newPassword))
    }

    private fun ChangePasswordViewModel.toCodeStep(): ChangePasswordViewModel {
        fillForm()
        onEvent(ChangePasswordEvent.Submit)
        return this
    }

    @Test
    fun theFormStartsBlockedAndKnowsTheMaskedAddress() {
        val state = viewModel().state.value

        assertEquals("a***@b.ru", state.maskedEmail)
        assertEquals(ChangePasswordStep.FORM, state.step)
        assertEquals(SubmitBlocker.ENTER_CURRENT_AND_NEW, state.blocker)
    }

    @Test
    fun typingUpdatesTheDerivedErrorsAndTheBlocker() {
        val viewModel = viewModel()

        viewModel.onEvent(ChangePasswordEvent.CurrentChanged(old))
        viewModel.onEvent(ChangePasswordEvent.NewChanged("short"))
        assertEquals(NewPasswordIssue.TooShort(5, 5), viewModel.state.value.newIssue)
        assertEquals(SubmitBlocker.NEW_TOO_SHORT, viewModel.state.value.blocker)

        viewModel.onEvent(ChangePasswordEvent.NewChanged(new))
        viewModel.onEvent(ChangePasswordEvent.RepeatChanged("different-password"))
        assertTrue(viewModel.state.value.repeatMismatch)
        assertEquals(SubmitBlocker.REPEAT_MISMATCH, viewModel.state.value.blocker)

        viewModel.onEvent(ChangePasswordEvent.RepeatChanged(new))
        assertNull(viewModel.state.value.blocker)
    }

    @Test
    fun theEyeTogglesAreIndependentPerField() {
        val viewModel = viewModel()

        viewModel.onEvent(ChangePasswordEvent.ToggleNew)

        val fields = viewModel.state.value.fields
        assertTrue(fields.showNew)
        assertFalse(fields.showCurrent)
        assertFalse(fields.showRepeat)
    }

    @Test
    fun aBlockedFormDoesNotCallTheServer() {
        val viewModel = viewModel()
        viewModel.onEvent(ChangePasswordEvent.CurrentChanged(old))

        viewModel.onEvent(ChangePasswordEvent.Submit)

        assertEquals(emptyList(), passwords.calls)
    }

    @Test
    fun aWrongCurrentPasswordMarksTheFieldUntilItIsEdited() {
        passwords.start = failure(PasswordError.WrongCurrentPassword)
        val viewModel = viewModel()
        viewModel.fillForm()

        viewModel.onEvent(ChangePasswordEvent.Submit)

        assertTrue(viewModel.state.value.currentWrong)
        assertEquals(SubmitBlocker.FIX_CURRENT, viewModel.state.value.blocker)
        assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
        assertFalse(viewModel.state.value.busy)

        viewModel.onEvent(ChangePasswordEvent.CurrentChanged("another"))
        assertFalse(viewModel.state.value.currentWrong)
        assertNull(viewModel.state.value.blocker)
    }

    @Test
    fun formFailuresBecomeBanners() {
        val viewModel = viewModel()
        viewModel.fillForm()

        passwords.start = failure(PasswordError.Network)
        viewModel.onEvent(ChangePasswordEvent.Submit)
        assertEquals(FormBanner.NETWORK, viewModel.state.value.banner)

        passwords.start = failure(PasswordError.RateLimited(30))
        viewModel.onEvent(ChangePasswordEvent.Submit)
        assertEquals(FormBanner.RATE_LIMITED, viewModel.state.value.banner)

        passwords.start = failure(PasswordError.Unknown(500, null))
        viewModel.onEvent(ChangePasswordEvent.Submit)
        assertEquals(FormBanner.FAILED, viewModel.state.value.banner)
    }

    @Test
    fun aSentCodeOpensTheCodeStepWithAResendCooldown() {
        val state = viewModel().toCodeStep().state.value

        assertEquals(ChangePasswordStep.CODE, state.step)
        assertEquals(60, state.code.resendInSeconds)
        assertEquals(listOf("start:$old"), passwords.calls)
    }

    @Test
    fun theSixthDigitSubmitsTheCodeAndSuccessPostsTheMessageAndFinishes() =
        runTest {
            val viewModel = viewModel().toCodeStep()

            viewModel.effects.test {
                viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

                assertEquals(ChangePasswordEffect.Finished, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertTrue("complete:482915:$new" in passwords.calls)
            messages.messages.test {
                assertEquals(UserMessage.PasswordChanged, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertEquals("", viewModel.state.value.fields.new, "the passwords are wiped when done")
        }

    @Test
    fun pastedTextKeepsOnlyTheDigits() {
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("48 29-15 "))

        assertTrue("complete:482915:$new" in passwords.calls)
    }

    @Test
    fun incompleteCodesAreNotSubmitted() {
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("4829"))

        assertEquals("4829", viewModel.state.value.code.digits)
        assertEquals(1, passwords.calls.size)
    }

    @Test
    fun aWrongCodeCountsDownAttemptsAndTheFirstKeyClearsTheCells() {
        passwords.complete = failure(PasswordError.CodeInvalid)
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("111111"))
        var code = viewModel.state.value.code
        assertEquals(CodeProblem.WrongCode(4), code.problem)
        assertTrue(code.stale)
        assertEquals("111111", code.digits)

        // A key pressed on the stale cells: only the new digit counts.
        viewModel.onEvent(ChangePasswordEvent.CodeChanged("1111112"))
        code = viewModel.state.value.code
        assertEquals("2", code.digits)
        assertFalse(code.stale)
        assertEquals(CodeProblem.WrongCode(4), code.problem, "the message stays until the next submit")
    }

    @Test
    fun backspaceOnStaleCellsClearsThemAll() {
        passwords.complete = failure(PasswordError.CodeInvalid)
        val viewModel = viewModel().toCodeStep()
        viewModel.onEvent(ChangePasswordEvent.CodeChanged("111111"))

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("11111"))

        assertEquals("", viewModel.state.value.code.digits)
    }

    @Test
    fun fiveWrongCodesKillTheCodeUntilANewOneIsRequested() {
        passwords.complete = failure(PasswordError.CodeInvalid)
        val viewModel = viewModel().toCodeStep()

        repeat(5) { round ->
            viewModel.onEvent(ChangePasswordEvent.CodeChanged("00000$round"))
            // Backspace on the red cells clears them for the next try.
            viewModel.onEvent(ChangePasswordEvent.CodeChanged(""))
        }

        assertEquals(CodeProblem.Dead, viewModel.state.value.code.problem)
        val before = passwords.calls.size
        viewModel.onEvent(ChangePasswordEvent.CodeChanged("123456"))
        assertEquals(before, passwords.calls.size, "a dead code accepts no more input")
    }

    @Test
    fun aNetworkErrorKeepsTheDigitsAndRetryResubmitsThem() {
        passwords.complete = failure(PasswordError.Network)
        val viewModel = viewModel().toCodeStep()
        viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))
        assertEquals(CodeProblem.Network, viewModel.state.value.code.problem)
        assertEquals("482915", viewModel.state.value.code.digits)

        passwords.complete = PasswordResult.Success(Unit)
        viewModel.onEvent(ChangePasswordEvent.RetryCode)

        assertEquals(2, passwords.calls.count { it.startsWith("complete:") })
    }

    @Test
    fun aRateLimitLocksCodeEntry() {
        passwords.complete = failure(PasswordError.RateLimited(3600))
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

        assertEquals(CodeProblem.Locked(LocalTime(13, 0), 3600), viewModel.state.value.code.problem)
    }

    @Test
    fun aRetryAfterBeyondTheContractIsCoercedToTheMaximumLock() {
        passwords.complete = failure(PasswordError.RateLimited(Long.MAX_VALUE))
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

        assertEquals(CodeProblem.Locked(LocalTime(13, 0), 3600), viewModel.state.value.code.problem)
    }

    @Test
    fun theLockOpensEntryAgainByItself() =
        runTest {
            passwords.complete = failure(PasswordError.RateLimited(120))
            val viewModel = viewModel().toCodeStep()
            viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))
            assertIs<CodeProblem.Locked>(viewModel.state.value.code.problem)

            advanceTimeBy(121_000)

            assertNull(viewModel.state.value.code.problem)
        }

    @Test
    fun theCodeDigitsNeverAppearInTheStateText() {
        val viewModel = viewModel().toCodeStep()
        viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

        assertFalse(
            "482915" in
                viewModel.state.value.code
                    .toString(),
        )
        assertFalse(
            new in
                viewModel.state.value.fields
                    .toString(),
        )
    }

    @Test
    fun aWeakPasswordAfterTheCodeSendsTheUserBackToTheForm() {
        passwords.complete = failure(PasswordError.WeakPassword)
        val viewModel = viewModel().toCodeStep()

        viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

        assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
        assertEquals(NewPasswordIssue.Rejected, viewModel.state.value.newIssue)
        assertEquals(SubmitBlocker.NEW_REJECTED, viewModel.state.value.blocker)

        viewModel.onEvent(ChangePasswordEvent.NewChanged("$new!"))
        viewModel.onEvent(ChangePasswordEvent.RepeatChanged("$new!"))
        assertNull(viewModel.state.value.blocker, "editing the refused password lifts the block")
    }

    @Test
    fun leavingTheCodeStepStopsItsTimer() =
        runTest {
            passwords.complete = failure(PasswordError.WeakPassword)
            val viewModel = viewModel().toCodeStep()
            viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))
            val seconds = viewModel.state.value.code.resendInSeconds

            advanceTimeBy(10_000)

            assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
            assertEquals(seconds, viewModel.state.value.code.resendInSeconds)
        }

    @Test
    fun resendFailuresAreTypedNetworkLockedOrFailed() =
        runTest {
            val viewModel = viewModel().toCodeStep()
            advanceTimeBy(61_000)

            passwords.start = failure(PasswordError.Network)
            viewModel.onEvent(ChangePasswordEvent.ResendCode)
            assertEquals(CodeProblem.Network, viewModel.state.value.code.problem)

            passwords.start = failure(PasswordError.Unknown(500, null))
            viewModel.onEvent(ChangePasswordEvent.ResendCode)
            assertEquals(CodeProblem.Failed, viewModel.state.value.code.problem)

            passwords.start = failure(PasswordError.RateLimited(90))
            viewModel.onEvent(ChangePasswordEvent.ResendCode)
            assertEquals(CodeProblem.Locked(LocalTime(12, 1, 30), 90), viewModel.state.value.code.problem)
        }

    @Test
    fun aResendAnswerThatArrivesAfterLeavingTheCodeStepIsIgnored() =
        runTest {
            val viewModel = viewModel().toCodeStep()
            advanceTimeBy(61_000)
            passwords.startGate = CompletableDeferred()
            viewModel.onEvent(ChangePasswordEvent.ResendCode)
            assertTrue(viewModel.state.value.code.resending)

            viewModel.onEvent(ChangePasswordEvent.Back)
            assertEquals(ChangePasswordStep.CODE, viewModel.state.value.step, "back waits for the running request")
            passwords.startGate?.complete(Unit)

            assertEquals(false, viewModel.state.value.code.resending)
        }

    @Test
    fun backIsIgnoredWhileTheFormIsBusy() {
        val viewModel = viewModel()
        viewModel.fillForm()
        passwords.startGate = CompletableDeferred()
        viewModel.onEvent(ChangePasswordEvent.Submit)
        assertTrue(viewModel.state.value.busy)

        viewModel.onEvent(ChangePasswordEvent.Back)

        assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
        assertTrue(viewModel.state.value.busy)
    }

    @Test
    fun aFailedForgotRequestKeepsWhatTheUserTyped() {
        passwords.forgotStart = failure(PasswordError.Network)
        val viewModel = viewModel()
        viewModel.fillForm()

        viewModel.onEvent(ChangePasswordEvent.ForgotCurrent)

        assertEquals(old, viewModel.state.value.fields.current)
        assertEquals(new, viewModel.state.value.fields.new)
    }

    @Test
    fun resendIsLockedByTheTimerThenSendsANewCodeAndResetsEverything() =
        runTest {
            val viewModel = viewModel().toCodeStep()
            viewModel.onEvent(ChangePasswordEvent.ResendCode)
            assertEquals(1, passwords.calls.size, "no resend during the cooldown")

            advanceTimeBy(60_001)
            assertEquals(0, viewModel.state.value.code.resendInSeconds)
            viewModel.onEvent(ChangePasswordEvent.CodeChanged("123"))
            viewModel.onEvent(ChangePasswordEvent.ResendCode)

            assertEquals(2, passwords.calls.count { it == "start:$old" })
            val code = viewModel.state.value.code
            assertEquals("", code.digits)
            assertTrue(code.justResent)
            assertEquals(60, code.resendInSeconds)
        }

    @Test
    fun backFromTheCodeReturnsToTheFormAndFromTheFormLeaves() =
        runTest {
            val viewModel = viewModel().toCodeStep()

            viewModel.onEvent(ChangePasswordEvent.Back)
            assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
            assertEquals(old, viewModel.state.value.fields.current, "the form keeps what was typed")

            viewModel.effects.test {
                viewModel.onEvent(ChangePasswordEvent.Back)
                assertEquals(ChangePasswordEffect.Leave, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- "Не помню текущий пароль" ------------------------------------------------------------------------------

    private fun ChangePasswordViewModel.toForgotNewPassword(code: String = "482915"): ChangePasswordViewModel {
        onEvent(ChangePasswordEvent.ForgotCurrent)
        onEvent(ChangePasswordEvent.CodeChanged(code))
        return this
    }

    @Test
    fun forgotSendsTheCodeWithoutAskingForThePassword() {
        val viewModel = viewModel()

        viewModel.onEvent(ChangePasswordEvent.ForgotCurrent)

        assertEquals(listOf("forgotStart"), passwords.calls)
        assertEquals(ChangePasswordStep.CODE, viewModel.state.value.step)
        assertEquals(PasswordFlow.FORGOT, viewModel.state.value.flow)
    }

    @Test
    fun aFailedForgotStartStaysOnTheFormWithABanner() {
        passwords.forgotStart = failure(PasswordError.Network)
        val viewModel = viewModel()

        viewModel.onEvent(ChangePasswordEvent.ForgotCurrent)

        assertEquals(ChangePasswordStep.FORM, viewModel.state.value.step)
        assertEquals(PasswordFlow.KNOWN, viewModel.state.value.flow)
        assertEquals(FormBanner.NETWORK, viewModel.state.value.banner)
    }

    @Test
    fun inTheForgotFlowTheCodeIsNotCheckedUntilTheNewPasswordIsGiven() {
        val viewModel = viewModel().toForgotNewPassword()

        assertEquals(ChangePasswordStep.NEW_PASSWORD, viewModel.state.value.step)
        assertEquals(listOf("forgotStart"), passwords.calls)
        assertEquals(SubmitBlocker.ENTER_NEW, viewModel.state.value.blocker)
    }

    @Test
    fun theForgotFlowFinishesWithTheNewPassword() =
        runTest {
            val viewModel = viewModel().toForgotNewPassword()
            viewModel.onEvent(ChangePasswordEvent.NewChanged(new))
            viewModel.onEvent(ChangePasswordEvent.RepeatChanged(new))

            viewModel.effects.test {
                viewModel.onEvent(ChangePasswordEvent.Submit)
                assertEquals(ChangePasswordEffect.Finished, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            assertTrue("completeForgot:482915:$new" in passwords.calls)
        }

    @Test
    fun aWrongCodeFoundAtTheEndSendsTheUserBackToTheCodeStep() {
        passwords.completeForgot = failure(PasswordError.CodeInvalid)
        val viewModel = viewModel().toForgotNewPassword()
        viewModel.onEvent(ChangePasswordEvent.NewChanged(new))
        viewModel.onEvent(ChangePasswordEvent.RepeatChanged(new))

        viewModel.onEvent(ChangePasswordEvent.Submit)

        assertEquals(ChangePasswordStep.CODE, viewModel.state.value.step)
        assertEquals(CodeProblem.WrongCode(4), viewModel.state.value.code.problem)
    }

    @Test
    fun aRefusedPasswordStaysOnTheNewPasswordStep() {
        passwords.completeForgot = failure(PasswordError.WeakPassword)
        val viewModel = viewModel().toForgotNewPassword()
        viewModel.onEvent(ChangePasswordEvent.NewChanged(new))
        viewModel.onEvent(ChangePasswordEvent.RepeatChanged(new))

        viewModel.onEvent(ChangePasswordEvent.Submit)

        assertEquals(ChangePasswordStep.NEW_PASSWORD, viewModel.state.value.step)
        assertEquals(NewPasswordIssue.Rejected, viewModel.state.value.newIssue)
        assertEquals(SubmitBlocker.NEW_REJECTED, viewModel.state.value.blocker)
        assertFalse(viewModel.state.value.busy)
    }

    @Test
    fun leavingTheNewPasswordStepAsksFirst() =
        runTest {
            val viewModel = viewModel().toForgotNewPassword()

            viewModel.onEvent(ChangePasswordEvent.Back)
            assertTrue(viewModel.state.value.leaveDialog)
            viewModel.onEvent(ChangePasswordEvent.DismissLeave)
            assertFalse(viewModel.state.value.leaveDialog)

            viewModel.effects.test {
                viewModel.onEvent(ChangePasswordEvent.ConfirmLeave)
                assertEquals(ChangePasswordEffect.Leave, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun eventsThatCarrySecretsNeverPrintThem() {
        listOf(
            ChangePasswordEvent.CurrentChanged("hunter2-secret"),
            ChangePasswordEvent.NewChanged("hunter2-secret"),
            ChangePasswordEvent.RepeatChanged("hunter2-secret"),
            ChangePasswordEvent.CodeChanged("hunter2-secret"),
        ).forEach { assertFalse("hunter2-secret" in it.toString(), it::class.simpleName) }
    }

    @Test
    fun digitsTypedWhileANewCodeIsBeingRequestedAreIgnored() =
        runTest {
            val viewModel = viewModel().toCodeStep()
            advanceTimeBy(61_000)
            passwords.startGate = CompletableDeferred()
            viewModel.onEvent(ChangePasswordEvent.ResendCode)

            viewModel.onEvent(ChangePasswordEvent.CodeChanged("482915"))

            assertEquals("", viewModel.state.value.code.digits)
            assertEquals(0, passwords.calls.count { it.startsWith("complete:") })
        }
}

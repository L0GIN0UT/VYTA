package app.vyta.ui.auth

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.onboarding.FloorDialog
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.components.VytaStepper
import app.vyta.ui.components.VytaStepperSize
import app.vyta.ui.components.VytaTextField
import app.vyta.ui.onboarding.FloorDialogView
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Small pieces added for the auth and onboarding screens, tested on their own. */
@RunWith(RobolectricTestRunner::class)
class ScreenPiecesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun typingAnInviteShowsItWithDashesWhileTheValueStaysRaw() {
        var raw by mutableStateOf("")
        compose.setContent {
            VytaTheme {
                VytaTextField(
                    value = raw,
                    onValueChange = { raw = it.filter(Char::isLetterOrDigit).uppercase().take(INVITE_LENGTH) },
                    label = "Invite",
                    visualTransformation = InviteVisualTransformation,
                    modifier = Modifier.testTag("invite"),
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("abcdefgh")

        assertEquals("ABCDEFGH", raw)
        compose.onNodeWithText("ABCD-EFGH").assertExists()
    }

    @Test
    fun theCaretMappingSkipsTheDashes() {
        val shown =
            InviteVisualTransformation.filter(
                androidx.compose.ui.text
                    .AnnotatedString("ABCDEFGHJKMN"),
            )
        val map = shown.offsetMapping
        assertEquals("ABCD-EFGH-JKMN", shown.text.text)
        assertEquals(listOf(0, 4, 6, 9, 11, 14), listOf(0, 4, 5, 8, 9, 12).map(map::originalToTransformed))
        assertEquals(listOf(0, 4, 4, 5, 8, 8, 12), listOf(0, 4, 5, 6, 9, 10, 14).map(map::transformedToOriginal))
    }

    @Test
    fun aBusyPrimaryButtonShowsItsLabelAndIgnoresClicks() {
        var clicks = 0
        compose.setContent {
            VytaTheme {
                VytaPrimaryButton(
                    text = "Sign in",
                    onClick = { clicks++ },
                    busyLabel = "Working",
                    modifier = Modifier.testTag("cta"),
                )
            }
        }

        compose.onNodeWithText("Working").assertExists()
        compose.onAllNodesWithText("Sign in").assertCountEquals(0)
        compose.onNodeWithTag("cta").performClick()
        assertEquals(0, clicks)
    }

    @Test
    fun aDisabledPrimaryButtonCanPrintItsReasonAboveIt() {
        compose.setContent {
            VytaTheme {
                Column {
                    VytaPrimaryButton(
                        text = "Next",
                        onClick = {},
                        enabled = false,
                        disabledReason = "Pick one first",
                        showReason = true,
                        modifier = Modifier.testTag("cta"),
                    )
                }
            }
        }

        compose.onNodeWithText("Pick one first").assertExists()
        compose.onNodeWithTag("cta").assertIsNotEnabled()
    }

    @Test
    fun aLabelledCompactStepperPrintsItsLabel() {
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = "Weight now",
                    valueText = "78,4",
                    unit = "кг",
                    decrementDescription = "less",
                    incrementDescription = "more",
                    onDecrement = {},
                    onIncrement = {},
                    rangeInfo = ProgressBarRangeInfo(78.4f, 30f..300f),
                    size = VytaStepperSize.Compact,
                    showLabel = true,
                )
            }
        }

        // The printed label is decorative for TalkBack: the value node carries the one spoken name.
        compose.onNodeWithContentDescription("Weight now").assertExists()
    }

    @Test
    fun theFloorDialogOffersTheLowerNormOnlyAboveTheAbsoluteMinimum() {
        var dialog by mutableStateOf(floorDialog(hard = false))
        val events = mutableListOf<OnboardingEvent>()
        compose.setContent { VytaTheme { FloorDialogView(dialog) { events += it } } }

        val keep = ApplicationProvider.getApplicationContext<Context>().getString(R.string.floor_keep, "1 050")
        compose.onNodeWithText(keep).assertExists().performClick()
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.FloorKeep), events)

        dialog = floorDialog(hard = true)
        compose.waitForIdle()
        compose.onAllNodesWithText(keep).assertCountEquals(0)
    }

    @Test
    fun effectsAreHeldBackUntilTheScreenIsResumedNotJustStarted() {
        val owner = TestOwner()
        val channel = Channel<String>(Channel.BUFFERED)
        val received = mutableListOf<String>()
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                CollectEffects(channel.receiveAsFlow()) { received += it }
            }
        }
        channel.trySend("first")
        compose.waitForIdle()
        assertEquals(listOf("first"), received)

        // Paused (a dialog or the permission screen is on top): started but not resumed, navigation would be ignored.
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.waitForIdle()
        channel.trySend("close")
        compose.waitForIdle()
        assertTrue("close" !in received, "an effect must wait while the screen is only started")

        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        assertEquals(listOf("first", "close"), received)
    }

    private class TestOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun floorDialog(hard: Boolean) =
        FloorDialog(
            requestedKcal = 1_050,
            floorKcal = 1_210,
            hardMinKcal = 1_000,
            goal = GoalChoice.CUT,
            hard = hard,
            floorIsBmr = true,
            tdeeKcal = 1_874,
            requestedKgPerWeek = -0.75,
            floorKgPerWeek = -0.6,
        )

    private companion object {
        const val INVITE_LENGTH = 12
    }
}

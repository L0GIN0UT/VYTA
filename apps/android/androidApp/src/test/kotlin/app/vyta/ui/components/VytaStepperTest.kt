package app.vyta.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LABEL = "Вес, килограммов"
private const val LESS = "Меньше"
private const val MORE = "Больше"
private const val TYPE_ACTION = "Ввести вес"

@RunWith(RobolectricTestRunner::class)
class VytaStepperTest {
    @get:Rule
    val compose = createComposeRule()

    private var steps by mutableStateOf(0)
    private var typed: Double? = null

    private fun stepper(canIncrement: Boolean = true, withTyping: Boolean = false) {
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = LABEL,
                    valueText = "78,4",
                    unit = "кг",
                    decrementDescription = LESS,
                    incrementDescription = MORE,
                    onDecrement = { steps-- },
                    onIncrement = { steps++ },
                    rangeInfo = ProgressBarRangeInfo(78.4f, 30f..300f),
                    canIncrement = canIncrement,
                    typing =
                        if (withTyping) VytaStepperTyping(30.0, 300.0, { typed = it }, TYPE_ACTION) else null,
                )
            }
        }
    }

    @Test
    fun aQuickTapStepsExactlyOnce() {
        stepper()

        compose.onNodeWithContentDescription(MORE).performClick()
        compose.mainClock.advanceTimeBy(2_000)

        assertEquals(1, steps)
    }

    @Test
    fun holdingARepeatingButtonKeepsStepping() {
        stepper()

        compose.onNodeWithContentDescription(MORE).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(StepperRepeat.HOLD_DELAY_MILLIS + 1_000)
        compose.onNodeWithContentDescription(MORE).performTouchInput { up() }
        val atRelease = steps

        compose.mainClock.advanceTimeBy(2_000)

        assertTrue(atRelease >= MIN_REPEATS, "expected repeated steps while held, got $atRelease")
        assertEquals(atRelease, steps, "must stop stepping once the finger is lifted")
    }

    @Test
    fun aDisabledButtonNeverSteps() {
        stepper(canIncrement = false)

        compose.onNodeWithContentDescription(MORE).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription(MORE).performTouchInput { up() }

        assertEquals(0, steps)
    }

    @Test
    fun buttonsAreAtLeast48dpTargets() {
        stepper()

        listOf(LESS, MORE).forEach {
            compose.onNodeWithContentDescription(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    @Test
    fun focusingTheValueDoesNotMoveItsBoxOrItsDigits() {
        stepper(withTyping = true)
        val idle = compose.onNodeWithContentDescription(LABEL).getBoundsInRoot()

        compose.onNodeWithContentDescription(LABEL).performClick()
        compose.waitForIdle()
        val focused = compose.onNode(hasSetTextAction()).getBoundsInRoot()
        compose.onNode(hasSetTextAction()).performTextReplacement("81,5")
        val typing = compose.onNode(hasSetTextAction()).getBoundsInRoot()

        assertEquals(idle.top, focused.top, "the box keeps its top when focused")
        assertEquals(idle.bottom - idle.top, focused.bottom - focused.top, "the box keeps its height when focused")
        assertEquals(focused.top, typing.top, "typing does not move the box")
        assertEquals(focused.bottom - focused.top, typing.bottom - typing.top, "typing does not change the height")
    }

    @Test
    fun tappingTheValueOpensAFieldAndDoneCommitsTheTypedNumber() {
        stepper(withTyping = true)

        compose.onNodeWithContentDescription(LABEL).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("81,5")
        compose.onNode(hasSetTextAction()).performImeAction()

        assertEquals(81.5, typed)
        compose.onNodeWithContentDescription(LABEL).assertExists()
    }

    @Test
    fun aTypedNumberIsClampedIntoTheBounds() {
        stepper(withTyping = true)

        compose.onNodeWithContentDescription(LABEL).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("999")
        compose.onNode(hasSetTextAction()).performImeAction()

        assertEquals(300.0, typed)
    }

    @Test
    fun textThatIsNotANumberKeepsTheOldValue() {
        stepper(withTyping = true)

        compose.onNodeWithContentDescription(LABEL).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("abc")
        compose.onNode(hasSetTextAction()).performImeAction()

        assertEquals(null, typed)
    }

    @Test
    fun aDragThatStartsOnAButtonIsAScrollNotAStep() {
        stepper()

        compose.onNodeWithContentDescription(MORE).performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f))
            up()
        }
        compose.mainClock.advanceTimeBy(2_000)

        assertEquals(0, steps)
    }

    @Test
    fun stoppedAtTheBoundByAHoldTheOtherButtonStillWorksAndNothingKeepsRunning() {
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = LABEL,
                    valueText = steps.toString(),
                    unit = "",
                    decrementDescription = LESS,
                    incrementDescription = MORE,
                    onDecrement = { steps-- },
                    onIncrement = { steps++ },
                    rangeInfo = ProgressBarRangeInfo(steps.toFloat(), 0f..BOUND.toFloat()),
                    canIncrement = steps < BOUND,
                    canDecrement = steps > 0,
                )
            }
        }

        compose.onNodeWithContentDescription(MORE).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(StepperRepeat.HOLD_DELAY_MILLIS + 5_000)
        assertEquals(BOUND, steps)
        compose.onNodeWithContentDescription(MORE).performTouchInput { up() }

        compose.onNodeWithContentDescription(LESS).performClick()
        compose.mainClock.advanceTimeBy(2_000)

        assertEquals(BOUND - 1, steps, "one step down, and no leftover repeat pushing the value back up")
    }

    @Test
    fun theButtonsAreDisabledWhileTheValueIsBeingTyped() {
        stepper(withTyping = true)

        compose.onNodeWithContentDescription(LABEL).performClick()

        compose.onNodeWithContentDescription(MORE).assertIsNotEnabled()
        compose.onNodeWithContentDescription(LESS).assertIsNotEnabled()
    }

    private companion object {
        const val BOUND = 5
        const val MIN_REPEATS = 4
    }
}

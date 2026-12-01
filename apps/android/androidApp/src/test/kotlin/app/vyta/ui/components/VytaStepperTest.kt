package app.vyta.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.abs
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
    fun typingAfterTheTapReplacesTheValueInsteadOfJoiningIt() {
        stepper(withTyping = true)

        compose.onNodeWithContentDescription(LABEL).performClick()
        // Typed key by key at the cursor, as on a phone: the old value must not stay in front of or behind it.
        compose.onNode(hasSetTextAction()).performTextInput("150")
        compose.onNode(hasSetTextAction()).performImeAction()

        assertEquals(150.0, typed)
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
    fun aListValueIsCentredInItsField() = valueCentred(labelled = false)

    @Test
    fun aFormValueIsCentredInItsField() = valueCentred(labelled = true)

    private fun valueCentred(labelled: Boolean) {
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = LABEL,
                    valueText = "100",
                    unit = "г",
                    decrementDescription = LESS,
                    incrementDescription = MORE,
                    onDecrement = {},
                    onIncrement = {},
                    rangeInfo = ProgressBarRangeInfo(100f, 0f..10_250f),
                    size = VytaStepperSize.Compact,
                    showLabel = labelled,
                    typing = VytaStepperTyping(0.0, 10_250.0, {}, TYPE_ACTION),
                )
            }
        }
        val number = compose.onNodeWithText("100", useUnmergedTree = true).getBoundsInRoot()
        val unit = compose.onNodeWithText("г", useUnmergedTree = true).getBoundsInRoot()
        val box = compose.onNodeWithContentDescription(LABEL).getBoundsInRoot()
        val groupCentre = (number.left + unit.right) / 2
        val boxCentre = (box.left + box.right) / 2
        assertTrue(abs((groupCentre - boxCentre).value) <= 1f, "value centred: group $groupCentre, field $boxCentre")
    }

    @Test
    fun theUnitSuffixStaysPutWhenAListFieldIsFocusedAndTyped() = suffixStaysPut(labelled = false)

    @Test
    fun theUnitSuffixStaysPutWhenAFormFieldIsFocusedAndTyped() = suffixStaysPut(labelled = true)

    private fun suffixStaysPut(labelled: Boolean) {
        run {
            compose.setContent {
                VytaTheme {
                    VytaStepper(
                        label = LABEL,
                        valueText = "250",
                        unit = "г",
                        decrementDescription = LESS,
                        incrementDescription = MORE,
                        onDecrement = {},
                        onIncrement = {},
                        rangeInfo = ProgressBarRangeInfo(250f, 0f..10_250f),
                        size = VytaStepperSize.Compact,
                        showLabel = labelled,
                        typing = VytaStepperTyping(0.0, 10_250.0, {}, TYPE_ACTION),
                    )
                }
            }
            val idleUnit = compose.onNodeWithText("г", useUnmergedTree = true).getBoundsInRoot()
            val idleNumber = compose.onNodeWithText("250", useUnmergedTree = true).getBoundsInRoot()
            val idleBox = compose.onNodeWithContentDescription(LABEL).getBoundsInRoot()

            compose.onNodeWithContentDescription(LABEL).performClick()
            compose.waitForIdle()
            val focusedUnit = compose.onNodeWithText("г", useUnmergedTree = true).getBoundsInRoot()
            val focusedBox = compose.onNode(hasSetTextAction()).getBoundsInRoot()
            // The value is as wide as itself (centred while idle), so the check types a value of the same width; a
            // longer one widens it.
            compose.onNode(hasSetTextAction()).performTextReplacement("300")
            val typedUnit = compose.onNodeWithText("г", useUnmergedTree = true).getBoundsInRoot()
            val typedBox = compose.onNode(hasSetTextAction()).getBoundsInRoot()

            // Precise assertion: the number is end-aligned right before the fixed suffix, so while the suffix and the
            // field box stay put, the last digit stays put too (the number grows to the left only).
            assertEquals(idleUnit, focusedUnit, "the suffix does not move on focus")
            assertEquals(idleUnit, typedUnit, "the suffix does not move while typing")
            assertEquals(idleNumber.right, idleUnit.left - 6.dp, "idle digits end right before the suffix")
            assertEquals(idleBox, focusedBox, "the field box does not move on focus")
            assertEquals(idleBox, typedBox, "the field box does not move while typing")
        }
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

        // Letters are not taken by the field at all: it still holds the old value, which is what is committed.
        assertEquals(78.4, typed)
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

    private fun assertNotClipped(text: String, maxLines: Int = 1) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.single()
        // The text's own extent must fit the width it was given (paragraph width is always the max, so not that).
        assertTrue(layout.getLineRight(0) <= layout.size.width + 0.5f, "\"$text\" is cut off horizontally")
        assertTrue(layout.lineCount <= maxLines, "\"$text\" takes more than $maxLines line(s)")
    }

    private fun compactAt200(valueText: String, unit: String) {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = LABEL,
                    valueText = valueText,
                    unit = unit,
                    decrementDescription = LESS,
                    incrementDescription = MORE,
                    onDecrement = {},
                    onIncrement = {},
                    rangeInfo = ProgressBarRangeInfo(1f, 0f..10_250f),
                    size = VytaStepperSize.Compact,
                )
            }
        }
    }

    @Test
    fun aFiveDigitValueWithItsUnitIsNotClippedAtTwoHundredPercent() {
        compactAt200("10 250", "г")

        assertNotClipped("10 250")
        assertNotClipped("г")
    }

    @Test
    fun aNamedUnitSuffixIsNotClippedAtTwoHundredPercent() {
        compactAt200("5,5", "× упаковка")

        assertNotClipped("5,5")
        // A long named unit may drop to a second line at 200 %, but is never cut.
        assertNotClipped("× упаковка", maxLines = 2)
    }

    private companion object {
        const val BOUND = 5
        const val MIN_REPEATS = 4
    }
}

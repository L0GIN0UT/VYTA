package app.vyta.ui.components

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PHONE_CONTENT_WIDTH = 328 // a 360 dp phone minus the 16 dp screen insets
private const val STEPPER_TAG = "stepper_under_test"
private const val EDGE_TOLERANCE = 0.5f

@RunWith(RobolectricTestRunner::class)
class VytaStepperLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private var valueText by mutableStateOf("2")

    private fun bounds(tag: String): DpRect = compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()

    @Test
    fun theUnitAndTheRightEdgeOfTheNumberDoNotMoveWhileTheValueChangesWidth() {
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = "Вода",
                    valueText = valueText,
                    unit = "л",
                    decrementDescription = "Меньше",
                    incrementDescription = "Больше",
                    onDecrement = {},
                    onIncrement = {},
                    rangeInfo = ProgressBarRangeInfo(2f, 1f..5f),
                    valueSlot = "5,00",
                    modifier = Modifier.width(PHONE_CONTENT_WIDTH.dp),
                )
            }
        }
        val unit0 = bounds(VytaStepperTags.UNIT)
        val number0 = bounds(VytaStepperTags.NUMBER)
        listOf("2,25", "2,5", "5,00").forEach { next ->
            valueText = next
            compose.waitForIdle()
            val unit = bounds(VytaStepperTags.UNIT)
            val number = bounds(VytaStepperTags.NUMBER)
            assertNear(unit0.left, unit.left, "unit moved for $next")
            assertNear(unit0.right, unit.right, "unit resized for $next")
            assertNear(number0.right, number.right, "number right edge moved for $next")
            assertNear(number0.left, number.left, "number slot resized for $next")
        }
    }

    @Test
    fun aLabelThatWouldWrapGetsItsOwnLineAboveTheStepper() {
        var label by mutableStateOf("Рост")
        compose.setContent {
            VytaTheme {
                VytaStepper(
                    label = label,
                    valueText = "72,0",
                    unit = "кг",
                    decrementDescription = "Меньше",
                    incrementDescription = "Больше",
                    onDecrement = {},
                    onIncrement = {},
                    rangeInfo = ProgressBarRangeInfo(72f, 30f..300f),
                    size = VytaStepperSize.Compact,
                    showLabel = true,
                    modifier = Modifier.width(PHONE_CONTENT_WIDTH.dp).testTag(STEPPER_TAG),
                )
            }
        }
        val short = compose.onNodeWithTag(STEPPER_TAG).getBoundsInRoot().height
        label = "Целевой вес в килограммах"
        compose.waitForIdle()
        val long = compose.onNodeWithTag(STEPPER_TAG).getBoundsInRoot().height
        assertTrue(long > short, "the long label must get its own line: $long vs $short")
    }

    private fun assertNear(
        expected: Dp,
        actual: Dp,
        message: String,
    ) = assertEquals(expected.value, actual.value, EDGE_TOLERANCE, message)
}

package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/**
 * Numeric stepper: [-] value [+]. Stateless; the caller owns the value and its formatting
 * (decimal comma, NBSP grouping via NumberFormat).
 *
 * Accessibility: the value is a single node with range semantics, so TalkBack announces it as an
 * adjustable control and swipe up/down calls [onIncrement]/[onDecrement]. The buttons keep 48 dp targets.
 *
 * @param label what is being adjusted, spoken by screen readers ("Вес, килограммов").
 * @param valueText already formatted value ("78,4").
 * @param unit short unit shown next to the value ("кг"); empty to hide.
 * @param rangeInfo current/range for the adjustable semantics.
 */
@Composable
fun VytaStepper(
    label: String,
    valueText: String,
    unit: String,
    decrementDescription: String,
    incrementDescription: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    rangeInfo: ProgressBarRangeInfo,
    modifier: Modifier = Modifier,
    size: VytaStepperSize = VytaStepperSize.Hero,
    canDecrement: Boolean = true,
    canIncrement: Boolean = true,
) {
    val numberStyle =
        if (size == VytaStepperSize.Hero) MaterialTheme.typography.displayLarge else MaterialTheme.typography.titleLarge
    val colors = VytaTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepperButton(R.drawable.ic_ph_minus, decrementDescription, size.buttonSize, canDecrement, onDecrement)
        Row(
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .semantics(mergeDescendants = true) {
                        contentDescription = label
                        stateDescription = if (unit.isEmpty()) valueText else "$valueText $unit"
                        progressBarRangeInfo = rangeInfo
                        setProgress { target ->
                            when {
                                target > rangeInfo.current && canIncrement -> onIncrement()
                                target < rangeInfo.current && canDecrement -> onDecrement()
                                else -> return@setProgress false
                            }
                            true
                        }
                    },
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(text = valueText, style = numberStyle, color = colors.ink)
            if (unit.isNotEmpty()) {
                Text(text = unit, style = MaterialTheme.typography.bodyLarge, color = colors.sec)
            }
        }
        StepperButton(R.drawable.ic_ph_plus, incrementDescription, size.buttonSize, canIncrement, onIncrement)
    }
}

@Composable
private fun StepperButton(
    @DrawableRes icon: Int,
    description: String,
    size: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .size(size)
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = description
                    if (!enabled) disabled()
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = if (enabled) colors.ink else colors.sec,
            modifier = Modifier.size(24.dp),
        )
    }
}

@VytaPreviews
@Composable
private fun StepperPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.L)) {
            VytaStepper(
                label = "Вес, килограммов",
                valueText = "78,4",
                unit = "кг",
                decrementDescription = "Меньше на 0,1 килограмма",
                incrementDescription = "Больше на 0,1 килограмма",
                onDecrement = {},
                onIncrement = {},
                rangeInfo = ProgressBarRangeInfo(78.4f, 20f..300f),
            )
            VytaStepper(
                label = "Порция, граммов",
                valueText = "10 250",
                unit = "г",
                decrementDescription = "Меньше на 10 граммов",
                incrementDescription = "Больше на 10 граммов",
                onDecrement = {},
                onIncrement = {},
                rangeInfo = ProgressBarRangeInfo(10250f, 0f..10_250f),
                size = VytaStepperSize.Compact,
                canIncrement = false,
            )
        }
    }
}

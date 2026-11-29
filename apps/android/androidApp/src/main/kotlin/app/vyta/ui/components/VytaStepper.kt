package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val HeroIconSize = 24.dp
private val CompactIconSize = 20.dp
private val HeroUnitGap = 6.dp
private val FieldBorderWidth = 1.5.dp
private val HeroMinFontSize = 36.sp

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
    val hero = size == VytaStepperSize.Hero
    val valueSemantics =
        Modifier.semantics(mergeDescendants = true) {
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
        }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (hero) Arrangement.SpaceBetween else Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepperButton(
            icon = R.drawable.ic_ph_minus,
            description = decrementDescription,
            hero = hero,
            enabled = canDecrement,
            onClick = onDecrement,
        )
        if (hero) {
            HeroValue(valueText, unit, valueSemantics.then(Modifier.weight(1f)))
        } else {
            CompactValue(valueText, unit, valueSemantics.then(Modifier.weight(1f)))
        }
        StepperButton(
            icon = R.drawable.ic_ph_plus,
            description = incrementDescription,
            hero = hero,
            enabled = canIncrement,
            onClick = onIncrement,
        )
    }
}

@Composable
private fun HeroValue(
    valueText: String,
    unit: String,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val numberStyle = MaterialTheme.typography.displayLarge
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(HeroUnitGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom,
    ) {
        // Hero numbers stay on one line and shrink on large font scales instead of wrapping digits.
        Text(
            text = valueText,
            style = numberStyle,
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = HeroMinFontSize, maxFontSize = numberStyle.fontSize),
            modifier = Modifier.weight(1f, fill = false),
        )
        if (unit.isNotEmpty()) {
            Text(
                text = unit,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                color = colors.sec,
            )
        }
    }
}

/** Bordered value field of list rows ("250 г"), 18 sp / 800 as in the meal editor mockup. */
@Composable
private fun CompactValue(
    valueText: String,
    unit: String,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.ButtonMedium)
                .border(FieldBorderWidth, colors.line, VytaShapes.Control),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (unit.isEmpty()) valueText else "$valueText $unit",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StepperButton(
    @DrawableRes icon: Int,
    description: String,
    hero: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = VytaTheme.colors
    val side: Dp = if (hero) VytaSpacing.ButtonLarge else VytaSpacing.ButtonMedium
    val radius = if (hero) VytaRadius.Button else VytaRadius.Control
    Box(
        modifier =
            Modifier
                .size(side)
                .clip(RoundedCornerShape(radius))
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
            modifier = Modifier.size(if (hero) HeroIconSize else CompactIconSize),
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
                label = "Овсянка, граммов",
                valueText = "250",
                unit = "г",
                decrementDescription = "Овсянка: меньше на 10 граммов",
                incrementDescription = "Овсянка: больше на 10 граммов",
                onDecrement = {},
                onIncrement = {},
                rangeInfo = ProgressBarRangeInfo(250f, 0f..10_250f),
                size = VytaStepperSize.Compact,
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

package app.vyta.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.components.vytaDashedBorder
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val ValueBoxWidth = 104.dp

/** Wide enough for "ккал" at 100 %; scaled with the font so every unit of the table has the same column. */
private val UnitColumnWidth = 44.dp
private val RowMinHeight = 52.dp
private val ValueFontSize = 17.sp
private val BoxBorder = 1.5.dp
private val ErrorBorder = 2.dp
private val MessageIcon = 16.dp
private const val STACKED_FONT_SCALE = 1.5f

/**
 * One value of the label table, as in the mockup: the name on the left, a 104 x 48 dp value box (17 sp, 800,
 * tabular figures) and a unit column on the right, at least 52 dp tall. From font scale 1.5 the name moves above
 * the box so neither is squeezed. A [note] under the name flags a doubtful value (dashed box, not just colour).
 */
@Composable
@Suppress("LongParameterList") // a form row: its label, unit, value, messages and keyboard in one place
internal fun NutrientRow(
    label: String,
    unit: String,
    spokenLabel: String,
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    imeAction: ImeAction,
    modifier: Modifier = Modifier,
    errorText: String? = null,
    note: String? = null,
) {
    val colors = VytaTheme.colors
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    val labelBlock: @Composable (Modifier) -> Unit = {
        Column(it) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
    }
    val field: @Composable (Modifier) -> Unit = {
        ValueBox(value, onValueChange, spokenLabel, errorText, note != null, focusRequester, imeAction, it)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
        if (stacked) {
            labelBlock(Modifier)
            Row(verticalAlignment = Alignment.CenterVertically) {
                field(Modifier.weight(1f))
                UnitText(unit)
            }
        } else {
            Row(Modifier.heightIn(min = RowMinHeight), verticalAlignment = Alignment.CenterVertically) {
                labelBlock(Modifier.weight(1f))
                field(Modifier.width(ValueBoxWidth))
                UnitText(unit)
            }
        }
        if (errorText != null) {
            Row(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                Icon(painterResource(R.drawable.ic_ph_warning_circle), null, Modifier.size(MessageIcon), colors.error)
                Text(errorText, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
        }
    }
}

@Composable
private fun UnitText(unit: String) {
    Text(
        unit,
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier =
            Modifier
                .width(
                    UnitColumnWidth * LocalDensity.current.fontScale.coerceAtLeast(1f),
                ).padding(start = VytaSpacing.S),
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
@Suppress("LongParameterList") // the box and everything it shows
private fun ValueBox(
    value: String,
    onValueChange: (String) -> Unit,
    spokenLabel: String,
    errorText: String?,
    doubtful: Boolean,
    focusRequester: FocusRequester,
    imeAction: ImeAction,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val shape = VytaShapes.Control
    val border =
        when {
            errorText != null -> Modifier.border(ErrorBorder, colors.error, shape)
            doubtful -> Modifier.vytaDashedBorder(colors.hatch, shape, BoxBorder)
            else -> Modifier.border(BoxBorder, colors.line, shape)
        }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle =
            MaterialTheme.typography.bodyLarge.copy(
                color = colors.ink,
                fontSize = ValueFontSize,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            ),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
        modifier =
            modifier
                .focusRequester(focusRequester)
                .semantics {
                    contentDescription = spokenLabel
                    if (errorText != null) error(errorText)
                },
        decorationBox = { inner ->
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .background(colors.surf, shape)
                        .then(border)
                        .padding(horizontal = VytaSpacing.S),
                contentAlignment = Alignment.Center,
            ) { inner() }
        },
    )
}

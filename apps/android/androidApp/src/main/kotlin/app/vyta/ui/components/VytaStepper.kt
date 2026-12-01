@file:Suppress("TooManyFunctions")

package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.PhonePreviews
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.heroAutoSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val HeroIconSize = 24.dp
private val CompactIconSize = 20.dp
private val HeroUnitGap = 6.dp
private val FieldBorderWidth = 1.5.dp
private val ButtonBorderWidth = 1.dp
private val ErrorBorderWidth = 2.dp
private val FormRowHeight = 80.dp

/** Two 48 dp buttons and the gaps around the value. */
private val StepperControlsWidth = 96.dp + 24.dp
private val FormValueWidth = 128.dp
private const val UNIT_SCALE = 0.78f
private const val NUMBER_FLOOR_TEXT = "8,8"

private val FormValueSize = 32.sp

/** Everything in a form row that is not the label: side padding, the value and the two buttons with their gaps. */
internal val FormControlsWidth = VytaSpacing.L * 2 + FormValueWidth + StepperControlsWidth

// The slot value never shrinks below this share of the hero size, however large the font: a floor, not a guess.
private const val MIN_SLOT_SHRINK = 0.4f

/**
 * Tap-to-type for a stepper: tapping the value opens a numeric field; the typed number is clamped into
 * [min]..[max] and reported through [onValue]. Text that is not a number keeps the old value.
 */
data class VytaStepperTyping(
    val min: Double,
    val max: Double,
    val onValue: (Double) -> Unit,
    /** Spoken action of the value ("Ввести значение"). */
    val actionDescription: String,
)

/**
 * Numeric stepper: [-] value [+]. Stateless apart from the transient "typing" mode; the caller owns the value
 * and its formatting (decimal comma, NBSP grouping via NumberFormat).
 *
 * Accessibility: the value is a single node with range semantics, so TalkBack announces it as an
 * adjustable control and swipe up/down calls [onIncrement]/[onDecrement]. The buttons keep 48 dp targets.
 * Pressing and holding a button repeats the step, faster the longer it is held (see [StepperRepeat]).
 *
 * @param label what is being adjusted, spoken by screen readers ("Вес, килограммов").
 * @param valueText already formatted value ("78,4").
 * @param unit short unit shown next to the value ("кг"); empty to hide.
 * @param rangeInfo current/range for the adjustable semantics.
 * @param typing enables tap-to-type on the value; null keeps the value read-only.
 * @param showLabel Compact only: a form row on `surf` (80 dp) with the label printed on the left (15 sp / 600) and the
 * value at 32 sp / 800 with a 14 sp secondary unit, as in the onboarding mockups. Off keeps the bordered list-row
 * field.
 * @param error Compact only: the value is outside what is accepted and its border turns to the error colour; the
 * caller also says why in text, so the state is never colour alone.
 * @param startEditing opens the field already in typing mode (previews and tests of the editing state).
 * @param valueSlot Hero only: the widest text the value can take ("5,00"). The number then sits right-aligned in a
 * slot that wide with the unit left-aligned after it, so stepping 2 -> 2,25 -> 2,5 never moves the unit or the
 * digits' right edge.
 */
@Composable
@Suppress("CyclomaticComplexMethod")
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
    typing: VytaStepperTyping? = null,
    showLabel: Boolean = false,
    error: Boolean = false,
    startEditing: Boolean = false,
    valueSlot: String? = null,
) {
    val hero = size == VytaStepperSize.Hero
    var editing by rememberSaveable { mutableStateOf(startEditing) }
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
    val formRow = showLabel && !hero
    // Inline when the label fits next to the controls on one line, otherwise it gets its own line.
    val labelWidth = rememberLabelWidth(label, formRow)
    // Inside a form (ProvideFormStacking) every row follows one decision, so sibling rows never differ.
    val formStacked = LocalFormStacked.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // The row's own width (not the screen's) decides: inside a sheet or a card it is narrower than the window.
        val availableWidth = maxWidth - VytaSpacing.L * 2
        val stacked =
            formRow && (formStacked ?: (labelWidth > availableWidth - FormValueWidth - StepperControlsWidth))
        val controls: @Composable RowScope.() -> Unit = {
            StepperButton(
                icon = R.drawable.ic_ph_minus,
                description = decrementDescription,
                hero = hero,
                enabled = canDecrement && !editing,
                onClick = onDecrement,
            )
            val valueModifier =
                valueSemantics.then(if (formRow && !stacked) Modifier.width(FormValueWidth) else Modifier.weight(1f))
            when {
                editing && typing != null -> {
                    StepperValueEditor(
                        label = label,
                        initialText = StepperInput.editableText(valueText),
                        unit = unit,
                        hero = hero,
                        formRow = formRow,
                        typing = typing,
                        onDone = { editing = false },
                        modifier = if (formRow && !stacked) Modifier.width(FormValueWidth) else Modifier.weight(1f),
                    )
                }

                formRow -> {
                    FormValue(valueText, unit, valueModifier.then(typing.tapToType { editing = true }))
                }

                hero && valueSlot != null -> {
                    HeroSlotValue(valueText, unit, valueSlot, valueModifier.then(typing.tapToType { editing = true }))
                }

                hero -> {
                    HeroValue(valueText, unit, valueModifier.then(typing.tapToType { editing = true }))
                }

                else -> {
                    CompactValue(valueText, unit, valueModifier.then(typing.tapToType { editing = true }), error)
                }
            }
            StepperButton(
                icon = R.drawable.ic_ph_plus,
                description = incrementDescription,
                hero = hero,
                enabled = canIncrement && !editing,
                onClick = onIncrement,
            )
        }
        val arrangement = if (hero) Arrangement.SpaceBetween else Arrangement.spacedBy(VytaSpacing.S)
        when {
            stacked -> {
                // Large fonts: the label gets its own line, so neither it nor the value is squeezed or broken.
                Column(
                    modifier = Modifier.fillMaxWidth().formSurface(),
                    verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                ) {
                    FormLabel(label, Modifier.fillMaxWidth())
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) { controls() }
                }
            }

            formRow -> {
                Row(
                    modifier = Modifier.fillMaxWidth().formSurface(),
                    horizontalArrangement = arrangement,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FormLabel(label, Modifier.weight(1f))
                    controls()
                }
            }

            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = arrangement,
                    verticalAlignment = Alignment.CenterVertically,
                ) { controls() }
            }
        }
    }
}

/** The style of a form row label, also measured by [ProvideFormStacking]. */
@Composable
internal fun formLabelStyle(): TextStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)

@Composable
private fun rememberLabelWidth(label: String, enabled: Boolean): Dp {
    if (!enabled) return 0.dp
    val measurer = rememberTextMeasurer()
    val style = formLabelStyle()
    val density = LocalDensity.current
    return remember(label, style, density) {
        with(density) {
            measurer
                .measure(label, style, softWrap = false, maxLines = 1)
                .size.width
                .toDp()
        }
    }
}

/** The label of a form row is printed for sighted users; the value node carries the one spoken name. */
@Composable
private fun FormLabel(label: String, modifier: Modifier) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = VytaTheme.colors.ink,
        modifier = modifier.clearAndSetSemantics {},
    )
}

@Composable
private fun Modifier.formSurface(): Modifier =
    this
        .heightIn(min = FormRowHeight)
        .clip(VytaShapes.Button)
        .background(VytaTheme.colors.surf)
        .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.S)

private fun VytaStepperTyping?.tapToType(onTap: () -> Unit): Modifier =
    if (this == null) {
        Modifier
    } else {
        Modifier.clickable(onClickLabel = actionDescription, role = Role.Button, onClick = onTap)
    }

@Composable
private fun HeroValue(
    valueText: String,
    unit: String,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val numberStyle = MaterialTheme.typography.displayLarge.stableValue()
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(HeroUnitGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top,
    ) {
        // Hero numbers stay on one line and shrink on large font scales instead of wrapping digits.
        Text(
            text = valueText,
            style = numberStyle,
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = heroAutoSize(numberStyle),
            modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
        )
        if (unit.isNotEmpty()) {
            Text(
                text = unit,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                color = colors.sec,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/** Test tags of the hero value parts, for the stability test of the slot layout. */
object VytaStepperTags {
    const val NUMBER = "stepper_number"
    const val UNIT = "stepper_unit"
}

/**
 * Hero value in a fixed-width number slot: the slot is as wide as [slot] ("5,00") in the hero style, the number is
 * right-aligned in it and the unit starts right after it. The figures are tabular, so the slot width is the same for
 * every value; if the whole group does not fit (large fonts) the font shrinks by one common factor, not per value.
 */
@Composable
private fun HeroSlotValue(
    valueText: String,
    unit: String,
    slot: String,
    modifier: Modifier,
) {
    val colors = VytaTheme.colors
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val unitStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal)
    val baseStyle = MaterialTheme.typography.displayLarge.stableValue()
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val gap = with(density) { HeroUnitGap.roundToPx() }
        val unitWidth = if (unit.isEmpty()) 0 else measurer.measure(unit, unitStyle, maxLines = 1).size.width + gap
        val slotWidth = measurer.measure(slot, baseStyle, maxLines = 1, softWrap = false).size.width
        val shrink = ((constraints.maxWidth - unitWidth).toFloat() / slotWidth).coerceIn(MIN_SLOT_SHRINK, 1f)
        val style = if (shrink < 1f) baseStyle.copy(fontSize = baseStyle.fontSize * shrink) else baseStyle
        val numberWidth = if (shrink < 1f) (slotWidth * shrink).toInt() else slotWidth
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = valueText,
                style = style,
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.End,
                modifier =
                    Modifier
                        .width(with(density) { numberWidth.toDp() })
                        .alignByBaseline()
                        .testTag(VytaStepperTags.NUMBER),
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(HeroUnitGap))
                Text(
                    text = unit,
                    style = unitStyle,
                    color = colors.sec,
                    modifier = Modifier.alignByBaseline().testTag(VytaStepperTags.UNIT),
                )
            }
        }
    }
}

/**
 * The value of a labelled form row: 32 sp / 800 digits and a 14 sp secondary unit. Same [ValueField] as the field that
 * replaces it while typing, so tapping it moves nothing.
 */
@Composable
private fun FormValue(
    valueText: String,
    unit: String,
    modifier: Modifier,
) {
    ValueField(
        unit = unit,
        style = valueStyle(formRow = true),
        modifier = modifier.heightIn(min = VytaSpacing.ButtonMedium),
        borderColor = null,
        // As wide as the value itself, so the value and its unit are centred in the field like a list value.
        reserveText = valueText,
    ) { style -> Text(valueText, style = style, color = VytaTheme.colors.ink, maxLines = 1, softWrap = false) }
}

/** Bordered value field of list rows ("250 г"), 18 sp / 800 as in the meal editor mockup. */
@Composable
private fun CompactValue(
    valueText: String,
    unit: String,
    modifier: Modifier,
    error: Boolean = false,
) {
    val colors = VytaTheme.colors
    ValueField(
        unit = unit,
        style = valueStyle(formRow = false),
        modifier = modifier.heightIn(min = VytaSpacing.ButtonMedium),
        borderColor = if (error) colors.error else colors.line,
        borderWidth = if (error) ErrorBorderWidth else FieldBorderWidth,
        // Reserved as wide as the value itself: the value and its unit are centred in the field. The editor starts
        // from the same width, so focusing moves nothing.
        reserveText = valueText,
    ) { style -> Text(valueText, style = style, color = colors.ink, maxLines = 1, softWrap = false) }
}

@Composable
private fun valueStyle(formRow: Boolean): TextStyle =
    if (formRow) {
        MaterialTheme.typography.displaySmall.copy(fontSize = FormValueSize, fontWeight = FontWeight.ExtraBold)
    } else {
        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold)
    }.stableValue()

/**
 * The one layout of a numeric value, used both idle and while typing: the number is end-aligned and the unit is a
 * fixed suffix right after it, so the last digit and the unit stay on the same pixels when the field takes focus and
 * while digits are typed (the number grows to the left). There is no auto-size: the size is the same constant in both
 * states, and the field is wide enough for the widest accepted value.
 */
@Composable
private fun ValueField(
    unit: String,
    style: TextStyle,
    modifier: Modifier,
    borderColor: Color?,
    borderWidth: Dp = FieldBorderWidth,
    reserveText: String? = null,
    number: @Composable (TextStyle) -> Unit,
) {
    // With a reserved width the number sits end-aligned in a box as wide as the widest accepted value, and the box
    // plus the unit are centred in the field: it looks centred and still does not move while typing.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val reserved: Dp? =
        reserveText?.let { text ->
            remember(text, style, density) {
                with(density) {
                    measurer
                        .measure(text, style, softWrap = false, maxLines = 1)
                        .size.width
                        .toDp()
                }
            }
        }
    val border = if (borderColor == null) Modifier else Modifier.border(borderWidth, borderColor, VytaShapes.Control)
    // The number always keeps room for a short value ("8,8"); the unit gives way (and may wrap) before it.
    val floor: Dp =
        remember(style, density) {
            with(
                density,
            ) {
                measurer
                    .measure(NUMBER_FLOOR_TEXT, style, softWrap = false, maxLines = 1)
                    .size.width
                    .toDp()
            }
        }
    val unitStyle = style.copy(fontSize = style.fontSize * UNIT_SCALE, fontWeight = FontWeight.Normal)
    val unitText: @Composable (Modifier, Int) -> Unit = { m, lines ->
        Text(text = unit, style = unitStyle, color = VytaTheme.colors.sec, modifier = m, maxLines = lines)
    }
    val numberBox: @Composable (Modifier) -> Unit = { m ->
        Box(modifier = m, contentAlignment = Alignment.CenterEnd) { number(style) }
    }
    // Centred: the field is taller (48 dp minimum) than one line of the value, and the value must sit in its middle.
    BoxWithConstraints(modifier = modifier.then(border), contentAlignment = Alignment.Center) {
        val unitMax = (maxWidth - VytaSpacing.M * 2 - floor - HeroUnitGap).coerceAtLeast(0.dp)
        // The longest word of the unit must fit beside the number; if not, the unit goes under it (same rule while
        // idle and typing, so nothing moves between the two).
        val longestWord =
            remember(unit, unitStyle, density) {
                with(density) {
                    unit.split(' ').maxOfOrNull {
                        measurer
                            .measure(it, unitStyle, softWrap = false, maxLines = 1)
                            .size.width
                            .toDp()
                    } ?: 0.dp
                }
            }
        if (unit.isNotEmpty() && longestWord > unitMax) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.M, vertical = VytaSpacing.Xs),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                numberBox(Modifier.widthIn(min = floor))
                unitText(Modifier, 2)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.M),
                horizontalArrangement = if (reserved != null) Arrangement.Center else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                numberBox(
                    if (reserved != null) {
                        // As wide as the widest value, but never narrower than the floor nor wider than the room.
                        Modifier.weight(1f, fill = false).layout { measurable, constraints ->
                            val width = maxOf(floor.roundToPx(), minOf(reserved.roundToPx(), constraints.maxWidth))
                            val placeable = measurable.measure(Constraints.fixedWidth(width))
                            layout(width, placeable.height) { placeable.place(0, 0) }
                        }
                    } else {
                        Modifier.weight(1f)
                    },
                )
                if (unit.isNotEmpty()) {
                    Spacer(Modifier.width(HeroUnitGap))
                    unitText(Modifier.widthIn(max = unitMax), 2)
                }
            }
        }
    }
}

/**
 * One set of text metrics for a value, idle or being typed: same line box (centred, no font padding) and tabular
 * figures, so the digits do not move by a pixel when the field takes focus or a digit is typed.
 */
private fun TextStyle.stableValue(): TextStyle =
    copy(
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        fontFeatureSettings = "tnum",
    )

/** Numeric field that replaces the value while typing; commits on "Done" or when focus is lost. */
@Composable
private fun StepperValueEditor(
    label: String,
    initialText: String,
    unit: String,
    hero: Boolean,
    formRow: Boolean,
    typing: VytaStepperTyping,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    // Opens with the whole value selected: typing replaces it ("150", not "150100" or "100150").
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialText, TextRange(0, initialText.length)))
    }
    val text = field.text
    val focusRequester = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val commit = {
        if (!finished) {
            finished = true
            StepperInput.parse(text, typing.min, typing.max)?.let(typing.onValue)
            onDone()
        }
    }
    // The same style as the idle value of the same variant, so focusing does not change a single metric.
    val style = if (hero) MaterialTheme.typography.displayLarge.stableValue() else valueStyle(formRow)
    BasicTextField(
        value = field,
        onValueChange = { if (StepperInput.fitsWhileTyping(it.text, typing.max)) field = it },
        singleLine = true,
        textStyle = style.copy(color = colors.ink, textAlign = if (hero) TextAlign.Center else TextAlign.End),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        decorationBox = { inner ->
            if (hero) {
                // Hero is top-aligned like its idle row, never centred by the field's own padding.
                Box(
                    modifier = Modifier.border(FieldBorderWidth, colors.accent, VytaShapes.Control),
                    contentAlignment = Alignment.TopCenter,
                ) { inner() }
            } else {
                ValueField(
                    unit = unit,
                    style = style,
                    modifier = Modifier.fillMaxWidth().heightIn(min = VytaSpacing.ButtonMedium),
                    borderColor = colors.accent,
                    // Starts as wide as the idle value (nothing moves on focus) and only grows when a longer number
                    // is typed.
                    reserveText = maxOf(initialText, text, compareBy { it.length }),
                ) { inner() }
            }
        },
        modifier =
            modifier
                .focusRequester(focusRequester)
                .semantics { contentDescription = label }
                .onFocusChanged {
                    if (it.isFocused) {
                        hadFocus = true
                    } else if (hadFocus) {
                        commit()
                    }
                },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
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
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            Modifier
                .size(side)
                .clip(RoundedCornerShape(radius))
                // `surf` plus a hairline: surf2 is nearly the screen colour and the shape would vanish.
                .background(colors.surf)
                .border(ButtonBorderWidth, colors.dockLine, RoundedCornerShape(radius))
                .indication(interactionSource, LocalIndication.current)
                .repeatingClickable(enabled, interactionSource, onClick)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                    if (!enabled) disabled()
                    // Screen readers activate the button without pointer events.
                    onClick(label = description) {
                        if (enabled) onClick()
                        enabled
                    }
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

/**
 * Press handling of the -/+ buttons.
 *
 * - A tap steps once, on release.
 * - Holding the finger still (within the touch slop) for [StepperRepeat.HOLD_DELAY_MILLIS] starts repeating at a
 *   shortening interval; the loop stops when the finger lifts, the gesture is cancelled, the button becomes
 *   disabled (a bound was reached) or the composable leaves the composition.
 * - Moving beyond the slop (the start of a scroll) cancels the gesture without a step.
 *
 * The gesture block is keyed on nothing, so a state change while holding cannot orphan the repeat job; the job is
 * always cancelled in a finally block.
 */
private fun Modifier.repeatingClickable(
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
): Modifier =
    composed {
        val scope = rememberCoroutineScope()
        val currentClick by rememberUpdatedState(onClick)
        val currentEnabled by rememberUpdatedState(enabled)
        pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (!currentEnabled) return@awaitEachGesture
                val press = PressInteraction.Press(down.position)
                interactionSource.tryEmit(press)
                var repeated = false
                val repeat =
                    scope.launch {
                        delay(StepperRepeat.HOLD_DELAY_MILLIS)
                        var interval = StepperRepeat.START_INTERVAL_MILLIS
                        while (isActive && currentEnabled) {
                            repeated = true
                            currentClick()
                            delay(interval)
                            interval = StepperRepeat.nextInterval(interval)
                        }
                    }
                var tapped = false
                try {
                    tapped = waitForTapOrAbort(down.id, down.position, viewConfiguration.touchSlop)
                } finally {
                    repeat.cancel()
                    val end = if (tapped) PressInteraction.Release(press) else PressInteraction.Cancel(press)
                    interactionSource.tryEmit(end)
                }
                if (tapped && !repeated && currentEnabled) currentClick()
            }
        }
    }

/** True if the pointer went up within [slop] of [start] without being consumed; false on cancel or a drag. */
private suspend fun AwaitPointerEventScope.waitForTapOrAbort(
    id: PointerId,
    start: Offset,
    slop: Float,
): Boolean {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return false
        when {
            change.isConsumed -> return false
            change.changedToUp() -> return true
            (change.position - start).getDistance() > slop -> return false
        }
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
                typing = VytaStepperTyping(30.0, 300.0, {}, "Ввести вес"),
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
                typing = VytaStepperTyping(0.0, 10_250.0, {}, "Ввести граммы"),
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

/** Labelled form rows with the widest realistic values; the 200 % variant checks the stacked layout. */
@VytaPreviews
@Composable
private fun LabelledStepperPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            VytaStepper(
                label = "Вес сейчас",
                valueText = "115,0",
                unit = "кг",
                decrementDescription = "Меньше на 100 граммов",
                incrementDescription = "Больше на 100 граммов",
                onDecrement = {},
                onIncrement = {},
                rangeInfo = ProgressBarRangeInfo(115f, 30f..300f),
                size = VytaStepperSize.Compact,
                showLabel = true,
            )
            VytaStepper(
                label = "Рост",
                valueText = "180",
                unit = "см",
                decrementDescription = "Меньше на сантиметр",
                incrementDescription = "Больше на сантиметр",
                onDecrement = {},
                onIncrement = {},
                rangeInfo = ProgressBarRangeInfo(180f, 120f..230f),
                size = VytaStepperSize.Compact,
                showLabel = true,
            )
        }
    }
}

/** Idle and editing side by side: the number and the unit must be on the same pixels in both rows. */
@PhonePreviews
@Composable
private fun NumberFieldIdleAndEditingPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            listOf(false, true).forEach { editing ->
                listOf(false, true).forEach { labelled ->
                    VytaStepper(
                        label = "Овсянка, граммов",
                        valueText = "10 250",
                        unit = "г",
                        decrementDescription = "Меньше",
                        incrementDescription = "Больше",
                        onDecrement = {},
                        onIncrement = {},
                        rangeInfo = ProgressBarRangeInfo(10_250f, 0f..10_250f),
                        size = VytaStepperSize.Compact,
                        showLabel = labelled,
                        typing = VytaStepperTyping(0.0, 10_250.0, {}, "Ввести граммы"),
                        startEditing = editing,
                    )
                }
            }
        }
    }
}

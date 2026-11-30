package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CardPaddingBottom = 12.dp
private val LineGap = 4.dp
private val AddTargetReserve = 56.dp
private val AddCircleSize = 36.dp
private val AddIconSize = 20.dp
private val CardPaddingStart = 16.dp
private val EmptyBorder = 1.dp
private val TextActionPadding = 16.dp
private val RepeatPaddingHorizontal = 14.dp
private val RepeatIconSize = 20.dp
private const val STACK_FONT_SCALE = 1.3f
private const val STACK_WIDTH_DP = 360

@Composable
internal fun MealTitle(title: String, time: String) {
    Text(
        text =
            buildAnnotatedString {
                append(title)
                if (time.isNotEmpty()) {
                    append(' ')
                    withStyle(SpanStyle(color = VytaTheme.colors.sec, fontWeight = FontWeight.Normal)) {
                        append(time)
                    }
                }
            },
        style = MaterialTheme.typography.titleMedium,
        color = VytaTheme.colors.ink,
    )
}

/** One logged item of a meal: the name (up to two lines) and its quantity ("250 г") aligned to the end. */
@Immutable
data class VytaMealLine(
    val name: String,
    val quantity: String,
)

/**
 * Confirmed meal: surface card with title, time, total kcal and the logged items as lines (name left, quantity
 * right). The card body is one tap target (opens the meal editor); [description] is its full spoken summary and
 * replaces the children's semantics so nothing is announced twice. The round "+" in the header is its own 48 dp
 * target that adds to this meal ([addDescription] names it), so a filled meal is never a dead end.
 */
@Composable
fun VytaMealCard(
    title: String,
    time: String,
    kcal: Int,
    kcalUnit: String,
    lines: List<VytaMealLine>,
    description: String,
    clickLabel: String,
    onClick: () -> Unit,
    addDescription: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Box(modifier = modifier.fillMaxWidth().clip(VytaShapes.Card).background(colors.surf)) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
                    .clearAndSetSemantics {
                        contentDescription = description
                        role = Role.Button
                    }.padding(bottom = CardPaddingBottom),
            verticalArrangement = Arrangement.spacedBy(LineGap),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .padding(start = CardPaddingStart, end = AddTargetReserve),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) { MealTitle(title, time) }
                VytaNumberText(value = kcal, unit = kcalUnit)
            }
            lines.forEach { MealLineRow(it) }
        }
        AddCircle(
            description = addDescription,
            onClick = onAdd,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = VytaSpacing.Xs),
        )
    }
}

@Composable
private fun MealLineRow(line: VytaMealLine) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = CardPaddingStart),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = line.name,
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = line.quantity,
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.sec,
        )
    }
}

/** The 36 dp soft-accent "+" inside a 48 dp touch target. */
@Composable
private fun AddCircle(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            modifier
                .size(VytaSpacing.MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(AddCircleSize).clip(CircleShape).background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_plus),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(AddIconSize),
            )
        }
    }
}

/** "Repeat yesterday's meal" action of an empty slot: a 48 dp soft-accent pill with a counter-clockwise arrow. */
data class VytaRepeatAction(
    val label: String,
    val description: String,
    val onClick: () -> Unit,
)

/**
 * Slot with nothing logged yet: quiet outline and a 48 dp text action ("Добавить").
 *
 * With [repeat] the card offers to copy the same meal from the previous day: the [hint] then describes that meal
 * ("Вчера: Овсянка 250 г, банан") and the card body itself still opens the add flow ([onAdd]).
 * [usualTime] ("обычно в 19:30") follows the title as a secondary-colour regular span.
 */
@Composable
fun VytaEmptyMealCard(
    title: String,
    hint: String?,
    actionLabel: String,
    actionDescription: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    repeat: VytaRepeatAction? = null,
    usualTime: String? = null,
) {
    val colors = VytaTheme.colors
    // On a narrow screen or with a large font the pill would squeeze the text to nothing: it goes below it.
    val narrow =
        LocalDensity.current.fontScale >= STACK_FONT_SCALE || LocalConfiguration.current.screenWidthDp < STACK_WIDTH_DP
    val container =
        modifier
            .fillMaxWidth()
            .clip(VytaShapes.Card)
            .then(
                if (repeat != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = actionDescription, onClick = onAdd)
                } else {
                    Modifier
                },
            ).background(colors.surf2)
            .border(EmptyBorder, colors.dockLine, VytaShapes.Card)
            .padding(start = CardPaddingStart, top = VytaSpacing.Xs, end = VytaSpacing.Xs, bottom = VytaSpacing.Xs)
    val text: @Composable (Modifier) -> Unit = { textModifier ->
        Column(modifier = textModifier) {
            // The usual time is a quiet regular-weight span after the name, as the time on a logged meal.
            MealTitle(title, usualTime.orEmpty())
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val action: @Composable () -> Unit = {
        if (repeat != null) {
            RepeatButton(repeat)
        } else {
            AddTextAction(actionLabel, actionDescription, onAdd)
        }
    }
    if (narrow) {
        // The action goes below the text, aligned to the end: the title keeps the whole width and never breaks
        // in the middle of a word.
        Column(modifier = container, verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
            text(Modifier.padding(top = VytaSpacing.S, end = VytaSpacing.M))
            Box(modifier = Modifier.align(Alignment.End)) { action() }
        }
    } else {
        Row(
            modifier = container,
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            text(Modifier.weight(1f))
            action()
        }
    }
}

@Composable
private fun AddTextAction(
    label: String,
    description: String,
    onAdd: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .clickable(role = Role.Button, onClickLabel = description, onClick = onAdd)
                .padding(horizontal = TextActionPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = VytaTheme.colors.accentText)
    }
}

@Composable
private fun RepeatButton(repeat: VytaRepeatAction) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .background(colors.accentSoft)
                .clickable(role = Role.Button, onClick = repeat.onClick)
                .semantics { contentDescription = repeat.description }
                .padding(horizontal = RepeatPaddingHorizontal),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_arrow_counter_clockwise),
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(RepeatIconSize),
        )
        Text(text = repeat.label, style = MaterialTheme.typography.labelMedium, color = colors.ink)
    }
}

@VytaPreviews
@Composable
private fun MealCardsPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaMealCard(
                title = "Завтрак",
                time = "8:40",
                kcal = 420,
                kcalUnit = "ккал",
                lines =
                    listOf(
                        VytaMealLine("Овсянка на молоке", "250 г"),
                        VytaMealLine("Банан", "1 шт"),
                        VytaMealLine("Кофе с молоком", "200 мл"),
                    ),
                description = "Завтрак, 420 килокалорий",
                clickLabel = "Изменить",
                onClick = {},
                addDescription = "Добавить в завтрак",
                onAdd = {},
            )
            VytaEmptyMealCard(
                title = "Перекус",
                hint = null,
                actionLabel = "Добавить",
                actionDescription = "Добавить перекус",
                onAdd = {},
            )
            VytaEmptyMealCard(
                title = "Ужин · обычно в 19:30",
                hint = "Вчера: Гречка с курицей 250 г, салат",
                actionLabel = "Добавить",
                actionDescription = "Добавить ужин",
                onAdd = {},
                repeat = VytaRepeatAction("Повторить", "Повторить вчерашний ужин", {}),
            )
        }
    }
}

@VytaPreviews
@Composable
private fun MealCardsEdgePreview() {
    VytaPreviewSurface {
        VytaMealCard(
            title = "Перекус",
            time = "16:05",
            kcal = 12_480,
            kcalUnit = "ккал",
            lines = listOf(VytaMealLine("Творожная масса глазированная в шоколаде с ванилью", "180 г")),
            description = "Перекус, 12 480 килокалорий",
            clickLabel = "Изменить",
            onClick = {},
            addDescription = "Добавить в перекус",
            onAdd = {},
        )
    }
}

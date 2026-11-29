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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CardPaddingVertical = 14.dp
private val CardPaddingStart = 16.dp
private val CardGap = 10.dp
private val EmptyBorder = 1.5.dp
private val ActionPillPadding = 16.dp
private val TextActionPadding = 16.dp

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

/**
 * Confirmed meal: surface card with title, time, total kcal and the logged items as chips.
 * The whole card is one tap target (opens the meal editor); [description] is the full spoken summary
 * and replaces the children's semantics so nothing is announced twice.
 */
@Composable
fun VytaMealCard(
    title: String,
    time: String,
    kcal: Int,
    kcalUnit: String,
    items: List<String>,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                }.padding(vertical = CardPaddingVertical, horizontal = CardPaddingStart),
        verticalArrangement = Arrangement.spacedBy(CardGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) { MealTitle(title, time) }
            VytaNumberText(value = kcal, unit = kcalUnit)
        }
        if (items.isNotEmpty()) {
            VytaChipRow { items.forEach { VytaChip(it) } }
        }
    }
}

/** Slot with nothing logged yet: quiet outline and a 48 dp text action ("Добавить"). */
@Composable
fun VytaEmptyMealCard(
    title: String,
    hint: String,
    actionLabel: String,
    actionDescription: String,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .border(EmptyBorder, colors.emptyLine, VytaShapes.Card)
                .padding(start = CardPaddingStart, top = VytaSpacing.Xs, end = VytaSpacing.Xs, bottom = VytaSpacing.Xs),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
            Text(text = hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
        Box(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Card)
                    .clickable(role = Role.Button, onClickLabel = actionDescription, onClick = onAdd)
                    .padding(horizontal = TextActionPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = actionLabel, style = MaterialTheme.typography.labelMedium, color = colors.accentText)
        }
    }
}

/** Accent pill used as the visual call to action of a draft card (the card itself is the tap target). */
@Composable
internal fun DraftActionPill(label: String) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .background(colors.accent)
                .padding(horizontal = ActionPillPadding)
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.onAccent)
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
                items = listOf("Овсянка на молоке 250 г", "Банан 1 шт", "Кофе с молоком 200 мл"),
                description = "Завтрак, 420 ккал, изменить",
                onClick = {},
            )
            VytaEmptyMealCard(
                title = "Перекус",
                hint = "пока пусто",
                actionLabel = "Добавить",
                actionDescription = "Добавить перекус",
                onAdd = {},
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
            items = listOf("Творожная масса глазированная в шоколаде с ванилью 180 г"),
            description = "Перекус, 12 480 ккал, изменить",
            onClick = {},
        )
    }
}

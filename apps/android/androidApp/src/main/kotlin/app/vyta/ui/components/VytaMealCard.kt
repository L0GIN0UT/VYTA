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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CardPaddingVertical = 12.dp
private val CardPaddingStart = 16.dp
private val CardPaddingEnd = 8.dp
private val EmptyBorder = 1.5.dp
private val DraftBorder = 1.5.dp
private val ActionPillHeight = 48.dp
private val ActionPillPadding = 16.dp
private val AddIconSize = 24.dp

@Composable
private fun MealTitle(title: String, time: String) {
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
 * The whole card is one tap target (opens the meal editor); [description] is the full spoken summary.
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
                .semantics { contentDescription = description }
                .padding(vertical = CardPaddingVertical, horizontal = CardPaddingStart),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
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

/**
 * Photo draft: dashed outline, grey wording, items as dashed chips. It is visibly "in progress"
 * and its accent action ("Проверить") is the only way to turn it into confirmed data.
 *
 * @param summary "черновик по фото ≈ 490 ккал".
 */
@Composable
fun VytaDraftMealCard(
    title: String,
    time: String,
    summary: String,
    actionLabel: String,
    items: List<String>,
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
                .vytaDashedBorder(colors.hatch, VytaShapes.Card, DraftBorder)
                .clickable(onClickLabel = actionLabel, role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {}
                .padding(top = 10.dp, start = CardPaddingStart, end = CardPaddingEnd, bottom = CardPaddingVertical),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                MealTitle(title, time)
                Text(text = summary, style = MaterialTheme.typography.bodySmall, color = colors.sec)
            }
            // Visual only: the card itself is the tap target, avoiding nested clickable regions.
            Box(
                modifier =
                    Modifier
                        .heightIn(min = ActionPillHeight)
                        .clip(VytaShapes.Card)
                        .background(colors.accent)
                        .padding(horizontal = ActionPillPadding)
                        .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(text = actionLabel, style = MaterialTheme.typography.labelMedium, color = colors.onAccent)
            }
        }
        if (items.isNotEmpty()) {
            VytaChipRow { items.forEach { VytaDraftChip(it) } }
        }
    }
}

/** Slot with nothing logged yet: quiet outline and a 48 dp add button. */
@Composable
fun VytaEmptyMealCard(
    title: String,
    hint: String,
    addDescription: String,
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
                    .size(VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Card)
                    .clickable(role = Role.Button, onClick = onAdd)
                    .semantics { contentDescription = addDescription },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_plus),
                contentDescription = null,
                tint = colors.accentText,
                modifier = Modifier.size(AddIconSize),
            )
        }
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
            VytaDraftMealCard(
                title = "Обед",
                time = "13:15",
                summary = "черновик по фото ≈ 490 ккал",
                actionLabel = "Проверить",
                items = listOf("гречка ~150 г", "курица ~140 г", "масло?"),
                onClick = {},
            )
            VytaEmptyMealCard(title = "Ужин", hint = "пока пусто", addDescription = "Добавить в ужин", onAdd = {})
        }
    }
}

@VytaPreviews
@Composable
private fun MealCardsEdgePreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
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
}

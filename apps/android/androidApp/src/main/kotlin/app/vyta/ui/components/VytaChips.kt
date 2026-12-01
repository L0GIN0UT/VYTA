package app.vyta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val ChipHorizontal = 10.dp
private val ChipVertical = 6.dp
private val DraftChipVertical = 5.dp
private val RadioChipBorder = 1.5.dp
private val ChipGap = 6.dp
private val DraftChipBorder = 1.dp

/** Read-only chip for a logged item ("Овсянка на молоке 250 г"). Not tappable, so it may be small. */
@Composable
fun VytaChip(text: String, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = colors.ink,
        modifier =
            modifier
                .clip(VytaShapes.Chip)
                .background(colors.surf2)
                .padding(horizontal = ChipHorizontal, vertical = ChipVertical),
    )
}

/**
 * Chip for an unconfirmed item from a photo draft: dashed outline and grey text, never filled,
 * so it cannot be mistaken for confirmed data.
 *
 * @param spokenText what screen readers say; spell out symbols ("около 150 граммов" instead of "~150 г").
 */
@Composable
fun VytaDraftChip(
    text: String,
    modifier: Modifier = Modifier,
    spokenText: String = text,
) {
    val colors = VytaTheme.colors
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = colors.sec,
        modifier =
            modifier
                .vytaDashedBorder(colors.hatch, VytaShapes.Chip, DraftChipBorder)
                .padding(horizontal = ChipHorizontal, vertical = DraftChipVertical)
                .semantics { contentDescription = spokenText },
    )
}

/** Wrapping row for chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VytaChipRow(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ChipGap),
        verticalArrangement = Arrangement.spacedBy(ChipGap),
    ) { content() }
}

/**
 * Wrapping row of [VytaRadioChip]s; marks them as one single-choice group for screen readers.
 *
 * @param label what is being chosen ("Приём пищи"), announced for the group.
 */
@Composable
fun VytaRadioChipRow(
    modifier: Modifier = Modifier,
    label: String? = null,
    content: @Composable FlowRowScope.() -> Unit,
) {
    val group = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    VytaChipRow(modifier = modifier.selectableGroup().then(group), content = content)
}

/**
 * Single-choice chip (unit, meal slot). 48 dp tall; selected state is conveyed by the accent fill
 * (unselected chips are outlined) and by `selected` semantics for screen readers.
 * Place chips inside a [VytaRadioChipRow].
 */
@Composable
fun VytaRadioChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes leadingIcon: Int? = null,
) {
    val colors = VytaTheme.colors
    val container = if (selected) colors.accent else Color.Transparent
    val content = if (selected) colors.onAccent else colors.ink
    Box(
        modifier =
            modifier
                .defaultMinSize(minHeight = VytaSpacing.MinTouchTarget, minWidth = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Control)
                .background(container)
                .then(
                    if (selected) {
                        Modifier
                    } else {
                        Modifier.border(BorderStroke(RadioChipBorder, colors.line), VytaShapes.Control)
                    },
                ).selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = VytaSpacing.M),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    painter = painterResource(leadingIcon),
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(RadioChipIcon),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = content,
                textAlign = TextAlign.Center,
                // The grid gives a chip as much room as its label needs: it is never wrapped or cut.
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private val RadioChipIcon = 18.dp

@VytaPreviews
@Composable
private fun ChipsPreview() {
    VytaPreviewSurface {
        VytaChipRow {
            VytaChip("Овсянка на молоке 250 г")
            VytaChip("Банан 1 шт")
            VytaDraftChip("гречка ~150 г", spokenText = "гречка, около 150 граммов")
            VytaDraftChip("масло?", spokenText = "возможно, масло")
        }
        VytaRadioChipRow {
            VytaRadioChip("Завтрак", selected = true, onClick = {})
            VytaRadioChip("Обед", selected = false, onClick = {})
            VytaRadioChip("Перекус", selected = false, onClick = {})
        }
    }
}

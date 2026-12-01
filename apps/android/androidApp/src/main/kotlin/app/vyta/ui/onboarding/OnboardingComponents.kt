package app.vyta.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CardBorder = 1.dp
private val CardBorderSelected = 2.dp

// Three cards ("Держать вес", "быстро") stop fitting a 360 dp row well before 150 %.
private const val STACK_FONT_SCALE = 1.15f

/**
 * A single-choice card (sex, activity, goal, pace). Selected is the 2 dp accent border on the soft accent fill, so
 * the choice never relies on colour alone: the radio role and the selected state are also spoken.
 */
@Composable
fun ChoiceCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    spoken: String? = null,
    horizontalPadding: Dp = VytaSpacing.L,
) {
    val colors = VytaTheme.colors
    val border =
        if (selected) {
            BorderStroke(
                CardBorderSelected,
                colors.accent,
            )
        } else {
            BorderStroke(CardBorder, colors.line)
        }
    Column(
        modifier =
            modifier
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Button)
                .background(if (selected) colors.accentSoft else colors.surf)
                .border(border, VytaShapes.Button)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier)
                .padding(horizontal = horizontalPadding, vertical = VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Cards side by side, stacked once the font is large (≥ 150 %) so labels like "Держать вес" never wrap mid-word.
 * Marks the group as one single-choice control for screen readers.
 */
@Composable
fun ChoiceGroup(
    modifier: Modifier = Modifier,
    titles: List<String>? = null,
    content: @Composable (Modifier) -> Unit,
) {
    // Measured when the titles are known: two cards stay side by side exactly while both titles fit; otherwise the
    // font-scale threshold decides.
    val stacked = if (titles != null) titlesOverflow(titles) else LocalDensity.current.fontScale >= STACK_FONT_SCALE
    if (stacked) {
        Column(
            modifier = modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) { content(Modifier.fillMaxWidth()) }
    } else {
        // Equal columns: the weight is applied by the caller through the modifier it receives.
        Row(
            modifier = modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) { content(Modifier.weight(1f)) }
    }
}

/** Whether the widest of [titles] (plus the card's side padding and border) is wider than one equal column. */
@Composable
private fun titlesOverflow(titles: List<String>): Boolean {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleMedium
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize.width
    val gap = with(density) { VytaSpacing.S.roundToPx() }
    val column =
        (window - with(density) { (VytaSpacing.Screen * 2).roundToPx() } - gap * (titles.size - 1)) / titles.size
    val chrome = with(density) { (VytaSpacing.L * 2 + CardBorderSelected * 2).roundToPx() }
    return titles.any { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width + chrome > column }
}

/** A labelled section of a form. */
@Composable
fun FormSection(
    label: String,
    modifier: Modifier = Modifier,
    inset: Dp = VytaSpacing.Xs,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
        // 4 dp in from the cards, like the headline above it (board: label padding-left 4).
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = VytaTheme.colors.ink,
            modifier = Modifier.padding(horizontal = inset),
        )
        content()
    }
}

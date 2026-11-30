package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing

private const val WIDE_COLUMNS = 4
private const val NARROW_COLUMNS = 2

/** What a chip needs besides its text: the 12 dp breathing room on both sides. */
private val ChipSidePadding = 12.dp

/**
 * [VytaRadioChip]s of equal width in a grid: four to a row while every label (plus 2 x 12 dp) fits in a quarter of
 * the width, otherwise two to a row, so a long label ("Перекус", "упаковка · 800 г") is never squeezed, wrapped or cut.
 * [labels] are the chip texts, measured at the current font scale. [chip] receives the weight modifier it must apply.
 */
@Composable
fun VytaRadioGrid(
    count: Int,
    modifier: Modifier = Modifier,
    label: String? = null,
    labels: List<String> = emptyList(),
    chip: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    val group = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cell = (maxWidth - VytaSpacing.S * (WIDE_COLUMNS - 1)) / WIDE_COLUMNS
        val widest =
            remember(labels, style, density) {
                with(density) {
                    labels.maxOfOrNull {
                        measurer
                            .measure(it, style, softWrap = false, maxLines = 1)
                            .size.width
                            .toDp()
                    }
                        ?: 0.dp
                }
            }
        val columns = if (widest + ChipSidePadding * 2 <= cell) WIDE_COLUMNS else NARROW_COLUMNS
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup().then(group),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            List(count) { it }.chunked(columns).forEach { rowIndexes ->
                Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                    rowIndexes.forEach { index -> chip(index, Modifier.weight(1f)) }
                    // A short last row keeps the same cell width as the rows above it.
                    repeat(columns - rowIndexes.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@VytaPreviews
@Composable
private fun RadioGridPreview() {
    val names = listOf("Завтрак", "Обед", "Ужин", "Перекус")
    VytaPreviewSurface {
        VytaRadioGrid(count = names.size, label = "Приём пищи", labels = names) { index, chipModifier ->
            VytaRadioChip(names[index], selected = index == 1, onClick = {}, modifier = chipModifier)
        }
    }
}

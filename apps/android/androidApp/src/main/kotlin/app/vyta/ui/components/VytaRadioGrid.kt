package app.vyta.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing

/** Up to this font scale a row of four meal chips fits; above it the chips go two to a row. */
private const val TWO_COLUMN_FONT_SCALE = 1.3f
private const val WIDE_COLUMNS = 4
private const val NARROW_COLUMNS = 2

/**
 * [VytaRadioChip]s of equal width in a grid: four to a row, two at large font sizes, so a long label ("Перекус",
 * "упаковка · 800 г") never gets squeezed. [chip] receives the weight modifier it must apply.
 */
@Composable
fun VytaRadioGrid(
    count: Int,
    modifier: Modifier = Modifier,
    label: String? = null,
    chip: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    val columns = if (LocalDensity.current.fontScale >= TWO_COLUMN_FONT_SCALE) NARROW_COLUMNS else WIDE_COLUMNS
    val group = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    Column(
        modifier = modifier.fillMaxWidth().selectableGroup().then(group),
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

@VytaPreviews
@Composable
private fun RadioGridPreview() {
    val names = listOf("Завтрак", "Обед", "Ужин", "Перекус")
    VytaPreviewSurface {
        VytaRadioGrid(count = names.size, label = "Приём пищи") { index, chipModifier ->
            VytaRadioChip(names[index], selected = index == 1, onClick = {}, modifier = chipModifier)
        }
    }
}

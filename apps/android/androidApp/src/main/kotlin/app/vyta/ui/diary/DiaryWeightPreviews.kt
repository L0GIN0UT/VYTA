package app.vyta.ui.diary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import app.vyta.shared.weight.WeightEntry
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaSpacing
import kotlinx.datetime.LocalDate

/** The diary's weight card in both states: not weighed yet, and weighed (a quiet line that opens the sheet). */
@VytaPreviews
@Composable
private fun WeightCardPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
            WeightCard(weight = null, onRecord = {})
            WeightCard(weight = WeightEntry(LocalDate(2026, 12, 1), 80.4, 0L, 0L), onRecord = {})
        }
    }
}

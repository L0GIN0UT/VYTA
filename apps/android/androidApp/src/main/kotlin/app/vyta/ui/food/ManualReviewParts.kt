package app.vyta.ui.food

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.vytaDashedBorder
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val NoteIconSize = 22.dp

/**
 * "Данные неполные — сверьте с упаковкой": the manual form opened from a scanner draft. A dashed outline marks it as
 * not confirmed, in the same way as other unconfirmed data in the app.
 */
@Composable
internal fun ReviewNote(modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .vytaDashedBorder(colors.hatch, VytaShapes.Card)
                .padding(horizontal = VytaSpacing.L, vertical = 14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(FoodTags.REVIEW_NOTE),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painterResource(R.drawable.ic_ph_info),
            contentDescription = null,
            tint = colors.sec,
            modifier = Modifier.size(NoteIconSize).padding(top = 1.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.manual_review_note_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.manual_review_note_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
    }
}

/** The note beside an empty per-100 value of a draft; null when the value is there or the form is no draft. */
@Composable
internal fun missingValueNote(review: Boolean, value: String): String? =
    stringResource(R.string.manual_review_missing).takeIf { review && value.isBlank() }

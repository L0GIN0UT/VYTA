package app.vyta.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.presentation.progress.HistoryRow
import app.vyta.shared.presentation.progress.HistoryUi
import app.vyta.ui.components.VytaNumberText
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import kotlin.math.abs

private val RowMinHeight = 56.dp
private val CaretSize = 18.dp
private val DeltaWidth = 46.dp
private val DateMinWidth = 80.dp
private const val NO_WEEKDAY_FONT_SCALE = 1.5f
private const val SAME_WEIGHT_TOLERANCE = 0.05

/** The latest weigh-ins; each opens the sheet in edit mode. "Все взвешивания" leads further, only past five. */
@Composable
internal fun HistoryBlock(
    history: HistoryUi,
    onOpen: (LocalDate) -> Unit,
    onAll: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.CardLarge)
                .background(VytaTheme.colors.surf)
                .padding(top = VytaSpacing.M, bottom = VytaSpacing.Xs)
                .testTag(ProgressTags.HISTORY),
    ) {
        Text(
            text = stringResource(R.string.progress_history_title),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = VytaTheme.colors.ink,
            modifier = Modifier.padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.Xs).semantics { heading() },
        )
        history.rows.forEachIndexed { index, row ->
            if (index > 0) {
                HorizontalDivider(
                    color = VytaTheme.colors.emptyLine,
                    modifier = Modifier.padding(start = VytaSpacing.L),
                )
            }
            HistoryRowItem(row, onClick = { onOpen(row.date) })
        }
        if (history.showAllRow) {
            HorizontalDivider(color = VytaTheme.colors.emptyLine)
            Text(
                text = stringResource(R.string.progress_history_all, history.total),
                style = MaterialTheme.typography.labelMedium,
                color = VytaTheme.colors.accentText,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = VytaSpacing.MinTouchTarget)
                        .clickable(role = Role.Button, onClick = onAll)
                        .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M)
                        .testTag(ProgressTags.HISTORY_ALL),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryRowItem(row: HistoryRow, onClick: () -> Unit) {
    val resources = LocalResources.current
    val weekday = LocalDensity.current.fontScale < NO_WEEKDAY_FONT_SCALE
    val date = resources.rowDate(row.date, weekday)
    val description =
        stringResource(
            R.string.progress_history_row_description,
            resources.rowDate(row.date, true),
            resources.spokenKg(row.weightKg),
        )
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .padding(start = VytaSpacing.L, end = VytaSpacing.M, top = VytaSpacing.Xs, bottom = VytaSpacing.Xs)
                .testTag(ProgressTags.historyRow(row.date)),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M - 2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = date,
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.ink,
            modifier = Modifier.weight(1f).widthIn(min = DateMinWidth),
        )
        VytaNumberText(
            value = formatWeight(row.weightKg),
            unit = stringResource(R.string.progress_history_kg),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = deltaText(row.deltaKg),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.sec,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = DeltaWidth),
        )
        Icon(
            painter = painterResource(R.drawable.ic_ph_caret_right),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(CaretSize),
        )
    }
}

private fun deltaText(delta: Double?): String =
    when {
        delta == null -> ""
        abs(delta) < SAME_WEIGHT_TOLERANCE -> "0"
        else -> signedWeight(delta)
    }

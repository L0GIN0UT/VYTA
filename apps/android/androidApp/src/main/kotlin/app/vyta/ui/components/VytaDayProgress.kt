package app.vyta.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val BarHeight = 14.dp
private val SegmentGap = 3.dp

private enum class Segment { Eaten, Draft, Rest }

/**
 * "Осталось на сегодня" hero + segmented day bar: confirmed kcal (accent), photo draft (grey hatch,
 * never accent, so it cannot look confirmed) and the unused rest (track).
 * Exceeding the plan is stated calmly ("Сверх плана"), without error color.
 */
@Composable
fun VytaDayProgress(progress: DayProgress, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val goalText = NumberFormat.integer(progress.goalKcal)
    val eatenText = NumberFormat.integer(progress.eatenKcal)
    val hasDraft = progress.draftKcal > 0
    val barDescription =
        if (hasDraft) {
            stringResource(
                R.string.day_progress_bar_description_draft,
                eatenText,
                NumberFormat.integer(progress.draftKcal),
            )
        } else {
            stringResource(R.string.day_progress_bar_description, eatenText, goalText)
        }
    val label = if (progress.isOverGoal) R.string.day_progress_over_label else R.string.day_progress_remaining_label
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(VytaSpacing.M)) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.sec,
        )
        VytaNumberText(
            value = if (progress.isOverGoal) progress.overKcal else progress.remainingKcal,
            unit = stringResource(R.string.day_progress_of_goal, goalText),
            style = MaterialTheme.typography.displayLarge,
        )
        DayBar(progress = progress, description = barDescription)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(R.string.day_progress_eaten, eatenText),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
            if (hasDraft) {
                Text(
                    text = stringResource(R.string.day_progress_draft, NumberFormat.integer(progress.draftKcal)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                )
            }
        }
    }
}

@Composable
private fun DayBar(progress: DayProgress, description: String) {
    val eaten by animateFloatAsState(progress.eatenFraction.toFloat(), vytaSpec(), label = "eaten")
    val draft by animateFloatAsState(progress.draftFraction.toFloat(), vytaSpec(), label = "draft")
    val rest = (1f - eaten - draft).coerceAtLeast(0f)
    val visible =
        listOf(Segment.Eaten to eaten, Segment.Draft to draft, Segment.Rest to rest).filter { it.second > MIN_WEIGHT }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(SegmentGap),
    ) {
        visible.forEachIndexed { index, (segment, weight) ->
            Box(
                modifier =
                    Modifier
                        .weight(weight)
                        .height(BarHeight)
                        .segmentFill(segment, segmentShape(index, visible.lastIndex)),
            )
        }
    }
}

@Composable
private fun Modifier.segmentFill(segment: Segment, shape: RoundedCornerShape): Modifier {
    val colors = VytaTheme.colors
    return when (segment) {
        Segment.Eaten -> this.clip(shape).background(colors.accent)
        Segment.Draft -> this.vytaHatch(stripeColor = colors.hatch, backgroundColor = colors.track, shape = shape)
        Segment.Rest -> this.clip(shape).background(colors.track)
    }
}

private const val MIN_WEIGHT = 0.0005f

private fun segmentShape(index: Int, lastIndex: Int): RoundedCornerShape {
    val outer: Dp = VytaRadius.ProgressOuter
    val inner: Dp = VytaRadius.ProgressInner
    return RoundedCornerShape(
        topStart = if (index == 0) outer else inner,
        bottomStart = if (index == 0) outer else inner,
        topEnd = if (index == lastIndex) outer else inner,
        bottomEnd = if (index == lastIndex) outer else inner,
    )
}

@VytaPreviews
@Composable
private fun DayProgressPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xxl)) {
            VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 490))
            VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 0, draftKcal = 0))
            VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 0))
            VytaDayProgress(DayProgress.of(goalKcal = 12_150, eatenKcal = 11_420, draftKcal = 3_000))
        }
    }
}

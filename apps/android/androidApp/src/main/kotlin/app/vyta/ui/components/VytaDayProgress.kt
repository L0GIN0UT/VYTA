package app.vyta.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaColors
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec

private val BarHeight = 14.dp
private val SegmentGap = 3.dp
private val OverOutline = 2.dp
private const val MIN_WEIGHT = 0.0005f

private enum class Segment { Eaten, Draft, Over, Rest }

/**
 * "Осталось на сегодня" hero + segmented day bar: confirmed kcal (accent), photo draft (grey hatch,
 * never accent, so it cannot look confirmed) and the unused rest (track).
 * Exceeding the plan is stated calmly ("Сверх плана") with an outlined excess segment, without error color.
 * Without a goal the hero shows what was eaten and the bar stays empty.
 * The whole hero is one TalkBack node with a full spoken summary.
 */
@Composable
fun VytaDayProgress(progress: DayProgress, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val goalText = NumberFormat.integer(progress.goalKcal)
    val eatenText = NumberFormat.integer(progress.eatenKcal)
    val draftText = NumberFormat.integer(progress.draftKcal)
    val hasDraft = progress.draftKcal > 0 && !progress.isOverGoal
    val spoken = spokenSummary(progress, hasDraft)
    val label =
        when {
            !progress.hasGoal -> R.string.day_progress_no_goal_label
            progress.isOverGoal -> R.string.day_progress_over_label
            else -> R.string.day_progress_remaining_label
        }
    val heroValue =
        when {
            !progress.hasGoal -> progress.eatenKcal
            progress.isOverGoal -> progress.overKcal
            else -> progress.remainingKcal
        }
    val heroUnit =
        if (progress.hasGoal && !progress.isOverGoal) {
            stringResource(R.string.day_progress_unit_of_goal, goalText)
        } else {
            stringResource(R.string.day_progress_unit)
        }
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
    ) {
        Text(text = stringResource(label), style = MaterialTheme.typography.bodyMedium, color = colors.sec)
        VytaNumberText(
            value = heroValue,
            unit = heroUnit,
            style = MaterialTheme.typography.displayLarge,
            unitStyle = MaterialTheme.typography.bodyLarge,
            fitOneLine = true,
        )
        DayBar(progress = progress, colors = colors)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            EatenCaption(eatenText = eatenText)
            when {
                progress.isOverGoal -> {
                    Text(
                        text = stringResource(R.string.day_progress_plan, goalText),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                }

                hasDraft -> {
                    Text(
                        text = stringResource(R.string.day_progress_draft, draftText),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.sec,
                    )
                }
            }
        }
    }
}

@Composable
private fun spokenSummary(progress: DayProgress, hasDraft: Boolean): String {
    val goalText = NumberFormat.integer(progress.goalKcal)
    val eatenText = NumberFormat.integer(progress.eatenKcal)
    val remainingText = NumberFormat.integer(progress.remainingKcal)
    return when {
        !progress.hasGoal -> {
            stringResource(R.string.day_progress_description_no_goal, eatenText)
        }

        progress.isOverGoal -> {
            stringResource(
                R.string.day_progress_description_over,
                eatenText,
                goalText,
                NumberFormat.integer(progress.overKcal),
            )
        }

        hasDraft -> {
            stringResource(
                R.string.day_progress_description_draft,
                remainingText,
                goalText,
                eatenText,
                NumberFormat.integer(progress.draftKcal),
            )
        }

        else -> {
            stringResource(R.string.day_progress_description, remainingText, goalText, eatenText)
        }
    }
}

@Composable
private fun EatenCaption(eatenText: String) {
    val colors = VytaTheme.colors
    Text(
        text =
            buildAnnotatedString {
                append(stringResource(R.string.day_progress_eaten_label))
                append(' ')
                withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight.Bold)) { append(eatenText) }
            },
        style = MaterialTheme.typography.bodySmall,
        color = colors.sec,
    )
}

@Composable
private fun DayBar(progress: DayProgress, colors: VytaColors) {
    val eaten by animateFloatAsState(progress.eatenFraction.toFloat(), vytaSpec(), label = "eaten")
    val draft by animateFloatAsState(progress.draftFraction.toFloat(), vytaSpec(), label = "draft")
    val over by animateFloatAsState(progress.overFraction.toFloat(), vytaSpec(), label = "over")
    val rest = if (progress.isOverGoal) 0f else (1f - eaten - draft).coerceAtLeast(0f)
    val visible =
        listOf(Segment.Eaten to eaten, Segment.Draft to draft, Segment.Over to over, Segment.Rest to rest)
            .filter { it.second > MIN_WEIGHT }
    val shapes = remember(visible.size) { List(visible.size) { segmentShape(it, visible.lastIndex) } }
    Row(
        modifier = Modifier.fillMaxWidth().height(BarHeight),
        horizontalArrangement = Arrangement.spacedBy(SegmentGap),
    ) {
        visible.forEachIndexed { index, (segment, weight) ->
            Box(
                modifier =
                    Modifier
                        .weight(weight)
                        .height(BarHeight)
                        .segmentFill(segment, shapes[index], colors),
            )
        }
    }
}

private fun Modifier.segmentFill(
    segment: Segment,
    shape: RoundedCornerShape,
    colors: VytaColors,
): Modifier =
    when (segment) {
        Segment.Eaten -> clip(shape).background(colors.accent)

        Segment.Draft -> vytaHatch(stripeColor = colors.hatch, backgroundColor = colors.track, shape = shape)

        // Outlined, not colored: "over" is information, not an error.
        Segment.Over -> clip(shape).background(colors.track).border(OverOutline, colors.ink, shape)

        Segment.Rest -> clip(shape).background(colors.track)
    }

private fun segmentShape(index: Int, lastIndex: Int): RoundedCornerShape {
    val outer = VytaRadius.ProgressOuter
    val inner = VytaRadius.ProgressInner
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
            VytaDayProgress(DayProgress.of(goalKcal = 0, eatenKcal = 320, draftKcal = 0))
            VytaDayProgress(DayProgress.of(goalKcal = 12_150, eatenKcal = 11_420, draftKcal = 3_000))
        }
    }
}

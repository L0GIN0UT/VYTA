package app.vyta.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaColors
import app.vyta.ui.theme.VytaPulse
import app.vyta.ui.theme.VytaRadius
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaPulse
import app.vyta.ui.theme.vytaSpec

private val BarHeight = 14.dp
private val SegmentGap = 3.dp
private val EndTickWidth = 1.dp
private const val OVER_HATCH_ALPHA = 0.4f
private val FooterGap = 4.dp

/** Gap between the label, the figure, the bar and the footer (mockup: 14 px). */
private val HeroGap = 14.dp
private const val MIN_WEIGHT = 0.0005f

/** Share of the bar reserved for a meal that is still being recognized (as in the processing mockup). */
private const val PENDING_FRACTION = 0.18f

/** Over the plan the bar has no free room, yet a meal being counted must stay visible: this much is enough. */
private const val PENDING_MIN_WEIGHT_WHEN_OVER = 0.05f

/** Bar order, left to right: eaten, photo draft, being recognized, excess, rest. */
private enum class Segment { Eaten, Draft, Pending, Over, Rest }

/**
 * A meal whose photo is still being recognized: shown as a pulsing hatched segment, so the day total is
 * visibly not final. Several can be pending at once; they share one segment and one footer line.
 *
 * @param footer footer text of this meal ("обед считается…"); several are joined on their own line.
 * @param spoken tail of the spoken summary ("обед ещё считается").
 */
@Immutable
data class VytaPendingMeal(
    val footer: String,
    val spoken: String,
)

/**
 * "Осталось на сегодня" hero + segmented day bar: confirmed kcal (accent), photo draft (grey hatch,
 * never accent, so it cannot look confirmed) and the unused rest (track).
 * Exceeding the plan is stated calmly ("Сверх плана") with an outlined excess segment, without error color.
 * Without a goal the hero shows what was eaten and the bar stays empty.
 * The whole hero is one TalkBack node with a full spoken summary.
 *
 * @param isToday false for past days: labels drop "сегодня".
 * @param remainingLabel the label while something is left ("Осталось на завтра" for tomorrow).
 * @param pending a meal still being recognized, or null.
 * @param caption optional trailing footer text when there is nothing else to say ("день только начался").
 */
@Composable
fun VytaDayProgress(
    progress: DayProgress,
    modifier: Modifier = Modifier,
    isToday: Boolean = true,
    pending: List<VytaPendingMeal> = emptyList(),
    caption: String? = null,
    @StringRes remainingLabel: Int = R.string.day_progress_remaining_label,
) {
    val colors = VytaTheme.colors
    val goalText = NumberFormat.integer(progress.goalKcal)
    val hasDraft = progress.draftKcal > 0
    val spoken = spokenSummary(progress, pending, isToday)
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(HeroGap),
    ) {
        Text(
            text = stringResource(heroLabel(progress, isToday, remainingLabel)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.sec,
        )
        VytaHeroNumber(
            value = NumberFormat.integer(heroValue(progress, isToday)),
            unit =
                if (progress.hasGoal && (!progress.isOverGoal || !isToday)) {
                    stringResource(R.string.day_progress_unit_of_goal, goalText)
                } else {
                    stringResource(R.string.day_progress_unit)
                },
        )
        if (!isToday) {
            pastDifferenceText(progress)?.let {
                Text(text = it, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            }
        }
        DayBar(progress = progress, pending = pending.isNotEmpty(), colors = colors)
        if (isToday) {
            DayFooter(
                progress = progress,
                trailing = trailingText(progress, hasDraft, caption),
                draftBelow = progress.isOverGoal && hasDraft,
                pendingFooter =
                    pending
                        .joinToString(
                            stringResource(R.string.day_progress_join),
                        ) { it.footer }
                        .ifEmpty { null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayFooter(
    progress: DayProgress,
    trailing: String?,
    draftBelow: Boolean,
    pendingFooter: String?,
) {
    val colors = VytaTheme.colors
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FooterGap)) {
        // The trailing text takes the rest of the line (right-aligned) or wraps below at large font scales.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            verticalArrangement = Arrangement.spacedBy(FooterGap),
        ) {
            EatenCaption(NumberFormat.integer(progress.eatenKcal))
            if (trailing != null) {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.sec,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (draftBelow) {
            Text(
                text = stringResource(R.string.day_progress_draft, NumberFormat.integer(progress.draftKcal)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // On its own line: next to the "eaten" caption it would be squeezed at large font scales.
        if (pendingFooter != null) {
            Text(
                text = pendingFooter,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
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
private fun DayBar(
    progress: DayProgress,
    pending: Boolean,
    colors: VytaColors,
) {
    val eaten by animateFloatAsState(progress.eatenFraction.toFloat(), vytaSpec(), label = "eaten")
    val draft by animateFloatAsState(progress.draftFraction.toFloat(), vytaSpec(), label = "draft")
    val over by animateFloatAsState(progress.overFraction.toFloat(), vytaSpec(), label = "over")
    val free = if (progress.isOverGoal) 0f else (1f - eaten - draft).coerceAtLeast(0f)
    val pendingTarget =
        when {
            !pending -> 0f
            progress.isOverGoal -> PENDING_MIN_WEIGHT_WHEN_OVER
            else -> PENDING_FRACTION.coerceAtMost(free)
        }
    val pendingWeight by animateFloatAsState(pendingTarget, vytaSpec(), label = "pending")
    val rest = if (progress.isOverGoal) 0f else (free - pendingWeight).coerceAtLeast(0f)
    val visible =
        listOf(
            Segment.Eaten to eaten,
            Segment.Draft to draft,
            Segment.Pending to pendingWeight,
            Segment.Over to over,
            Segment.Rest to rest,
        ).filter { it.second > MIN_WEIGHT }
    val shapes = remember(visible.size) { List(visible.size) { segmentShape(it, visible.lastIndex) } }
    val pulse = if (pending) rememberVytaPulse() else null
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
                        .segmentFill(segment, shapes[index], colors, pulse),
            )
        }
    }
}

private fun Modifier.segmentFill(
    segment: Segment,
    shape: RoundedCornerShape,
    colors: VytaColors,
    pulse: VytaPulse?,
): Modifier =
    when (segment) {
        Segment.Eaten -> {
            clip(shape).background(colors.accent)
        }

        Segment.Draft -> {
            vytaHatch(stripeColor = colors.hatch, backgroundColor = colors.track, shape = shape)
        }

        Segment.Pending -> {
            graphicsLayer { alpha = pulse?.alpha() ?: 1f }
                .vytaHatch(stripeColor = colors.hatch, backgroundColor = colors.track, shape = shape)
        }

        // Hatched in the ink colour, not colored: "over" is information, not an error.
        Segment.Over -> {
            alpha(
                OVER_HATCH_ALPHA,
            ).vytaHatch(stripeColor = colors.ink, backgroundColor = Color.Transparent, shape = shape)
        }

        // The track ends in a thin tick: where the norm ends, even when the track is nearly full.
        Segment.Rest -> {
            clip(shape).background(colors.track).drawEndTick(colors.line)
        }
    }

private fun Modifier.drawEndTick(color: Color): Modifier =
    drawBehind {
        val width = EndTickWidth.toPx()
        drawRect(color, topLeft = Offset(size.width - width, 0f), size = Size(width, size.height))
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
            VytaDayProgress(
                DayProgress.of(goalKcal = 2150, eatenKcal = 0, draftKcal = 0),
                caption = "день только начался",
            )
            VytaDayProgress(DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 490))
            VytaDayProgress(DayProgress.of(goalKcal = 0, eatenKcal = 320, draftKcal = 0), isToday = false)
            VytaDayProgress(
                DayProgress.of(goalKcal = 2150, eatenKcal = 420, draftKcal = 0),
                pending = listOf(VytaPendingMeal(footer = "обед считается…", spoken = "обед ещё считается")),
            )
            VytaDayProgress(
                DayProgress.of(goalKcal = 2150, eatenKcal = 2380, draftKcal = 0),
                pending =
                    listOf(
                        VytaPendingMeal(footer = "обед считается…", spoken = "обед ещё считается"),
                        VytaPendingMeal(footer = "ужин считается…", spoken = "ужин ещё считается"),
                    ),
            )
            VytaDayProgress(DayProgress.of(goalKcal = 12_150, eatenKcal = 11_420, draftKcal = 3_000))
        }
    }
}

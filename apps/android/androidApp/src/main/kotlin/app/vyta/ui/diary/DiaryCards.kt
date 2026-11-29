@file:Suppress("TooManyFunctions") // small cards of one screen, kept together

package app.vyta.ui.diary

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.shared.diary.DetailSums
import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.diary.WeekAverage
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.ui.components.spokenKcal
import app.vyta.ui.components.vytaHatch
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val CardPadding = VytaSpacing.L
private val IconSize = 22.dp
private val MiniBarHeight = 6.dp
private val MiniBarGap = 2.dp
private val FigureSize = 20.sp
private const val WHOLE_LITRE_TOLERANCE = 0.001

/** Fibre, sugar and salt of what is shown, as one quiet line ("at least" when some foods have no value). */
@Composable
internal fun DetailsLine(details: DetailSums, modifier: Modifier = Modifier) {
    val parts =
        listOf(
            stringResource(R.string.diary_detail_fiber, partialText(details.fiber)),
            stringResource(R.string.diary_detail_sugar, partialText(details.sugar)),
            stringResource(R.string.diary_detail_salt, partialText(details.salt)),
        )
    Text(
        text = parts.joinToString(stringResource(R.string.diary_join_dot)),
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
internal fun WaterCard(day: DiaryDayView, onAdd: () -> Unit) {
    val drunk = litres(day.waterMl)
    val goal = litres(day.waterGoalMl)
    val spoken =
        stringResource(R.string.diary_water_description, spokenLitres(day.waterMl), spokenLitres(day.waterGoalMl))
    InfoCard {
        // One TalkBack node for title and amount ("Вода: 1,2 литра из 2 литров"); the button stays its own node.
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) { contentDescription = spoken }
                    .testTag(DiaryTags.WATER_VALUE),
        ) {
            Text(
                text = stringResource(R.string.diary_water_title),
                style = MaterialTheme.typography.titleMedium,
                color = VytaTheme.colors.ink,
            )
            Text(
                text = stringResource(R.string.diary_water_progress, drunk, goal),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
        PillAction(
            label = stringResource(R.string.diary_water_add),
            description = stringResource(R.string.diary_water_add_description),
            onClick = onAdd,
            tag = DiaryTags.WATER_ADD,
        )
    }
}

/** "1,2 литра" for speech: whole litres decline by number, a fraction is always "литра". */
@Composable
private fun spokenLitres(ml: Int): String {
    val value = ml / MILLILITRES_PER_LITRE
    val whole = kotlin.math.abs(value - kotlin.math.round(value)) < WHOLE_LITRE_TOLERANCE
    val count = if (whole) kotlin.math.round(value).toInt() else FRACTION_COUNT
    return pluralStringResource(R.plurals.spoken_litres, count, litres(ml))
}

private const val MILLILITRES_PER_LITRE = 1000.0

/** Any count that selects the "few/other" form ("литра"), which is what fractions use. */
private const val FRACTION_COUNT = 2

@Composable
internal fun WeightCard(onRecord: () -> Unit) {
    InfoCard {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.diary_weight_title),
                style = MaterialTheme.typography.titleMedium,
                color = VytaTheme.colors.ink,
            )
            Text(
                text = stringResource(R.string.diary_weight_hint),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
        PillAction(
            label = stringResource(R.string.diary_weight_action),
            description = stringResource(R.string.diary_weight_description),
            onClick = onRecord,
            tag = DiaryTags.WEIGHT,
        )
    }
}

/** "До цели по белку ≈ 79 г" with one accent action that opens the search for the meal of this time of day. */
@Composable
internal fun ProteinInsight(leftG: Int, onAdd: () -> Unit) {
    InfoCard(modifier = Modifier.testTag(DiaryTags.INSIGHT)) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_lightbulb),
            contentDescription = null,
            tint = VytaTheme.colors.sec,
            modifier = Modifier.size(IconSize),
        )
        Text(
            text = stringResource(R.string.diary_insight_protein, leftG),
            style = MaterialTheme.typography.bodyMedium,
            color = VytaTheme.colors.ink,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Card)
                    .clickable(role = Role.Button, onClick = onAdd)
                    .padding(horizontal = VytaSpacing.M)
                    .testTag(DiaryTags.INSIGHT_ADD),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.diary_meal_add),
                style = MaterialTheme.typography.labelMedium,
                color = VytaTheme.colors.accentText,
            )
        }
    }
}

/** The calm note under an over-plan day: one day does not decide the week. */
@Composable
internal fun WeekCard(day: DiaryDayView) {
    val average = day.weekAverage ?: return
    val plan = day.plan?.kcal ?: return
    val within = average.averageKcal <= plan
    InfoCard(modifier = Modifier.testTag(DiaryTags.WEEK_CARD)) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
            Text(
                text = stringResource(if (within) R.string.diary_week_title else R.string.diary_week_title_neutral),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
            Text(
                text =
                    stringResource(
                        weekBodyRes(within, fullWeek = average.days == WeekAverage.WINDOW_DAYS),
                        NumberFormat.integer(average.averageKcal),
                        NumberFormat.integer(plan),
                        average.days,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

/** "...за N из 7 дней", or just "за неделю" when every day of the week counted. */
private fun weekBodyRes(within: Boolean, fullWeek: Boolean): Int =
    when {
        fullWeek && within -> R.string.diary_week_within_full
        fullWeek -> R.string.diary_week_over_full
        within -> R.string.diary_week_within
        else -> R.string.diary_week_over
    }

@Composable
private fun InfoCard(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(VytaTheme.colors.surf)
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .padding(start = CardPadding, top = VytaSpacing.S, end = VytaSpacing.S, bottom = VytaSpacing.S),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun PillAction(
    label: String,
    description: String,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .background(VytaTheme.colors.accentSoft)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(horizontal = VytaSpacing.L)
                .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = VytaTheme.colors.ink)
    }
}

/**
 * Slim summary above the list once the hero has scrolled away (F2_DiaryScrolled): label, 20 sp figure and the plan
 * and date, a 6 dp bar of eaten / draft / rest and a hairline. The text wraps as a flow, so at 200% it stacks cleanly.
 * One tap returns to the full summary.
 */
@Composable
internal fun CompactSummary(
    day: DiaryDayView,
    state: DiaryUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = day.progress
    val figure =
        when {
            !progress.hasGoal -> progress.eatenKcal
            progress.isOverGoal -> progress.overKcal
            else -> progress.remainingKcal
        }
    val label =
        when {
            !progress.hasGoal -> stringResource(R.string.diary_compact_eaten)
            progress.isOverGoal -> stringResource(R.string.diary_compact_over)
            else -> stringResource(R.string.diary_compact_remaining)
        }
    val date = dateText(state.date, state.today)
    val sub =
        if (progress.hasGoal) {
            stringResource(R.string.diary_compact_sub, NumberFormat.integer(progress.goalKcal), date)
        } else {
            date
        }
    val description = stringResource(R.string.diary_compact_description, label, spokenKcal(figure))
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(VytaTheme.colors.bg)
                .testTag(DiaryTags.COMPACT)
                .clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = description },
    ) {
        CompactTexts(label, NumberFormat.integer(figure), sub)
        MiniBar(day, modifier = Modifier.padding(horizontal = VytaSpacing.Xl))
        HorizontalDivider(modifier = Modifier.padding(top = VytaSpacing.S), color = VytaTheme.colors.dockLine)
    }
}

/**
 * Label, figure and the plan with the date: on one line sharing a text baseline; at a large font they stack, so
 * nothing is cut and the three never sit at different heights.
 */
@Composable
private fun CompactTexts(
    label: String,
    figure: String,
    sub: String,
) {
    val colors = VytaTheme.colors
    val figureStyle =
        MaterialTheme.typography.titleLarge.copy(fontSize = FigureSize, fontWeight = FontWeight.ExtraBold)
    val padding = Modifier.fillMaxWidth().padding(horizontal = VytaSpacing.Xl, vertical = VytaSpacing.S)
    if (LocalDensity.current.fontScale >= STACK_FONT_SCALE) {
        Column(modifier = padding) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = colors.sec)
            Text(text = figure, style = figureStyle, color = colors.ink)
            Text(text = sub, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
    } else {
        Row(modifier = padding, horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.sec,
                modifier = Modifier.alignByBaseline(),
            )
            Text(text = figure, style = figureStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
        }
    }
}

private const val STACK_FONT_SCALE = 1.3f

/** Eaten, draft and rest of the day in one thin bar; over the plan the whole bar is the eaten part. */
@Composable
private fun MiniBar(day: DiaryDayView, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    val progress = day.progress
    val eaten = if (progress.isOverGoal) 1f else progress.eatenFraction.toFloat()
    val draft = progress.draftFraction.toFloat()
    val rest = (1f - eaten - draft).coerceAtLeast(0f)
    val shape = RoundedCornerShape(MiniBarHeight / 2)
    Row(
        modifier = modifier.fillMaxWidth().height(MiniBarHeight),
        horizontalArrangement = Arrangement.spacedBy(MiniBarGap),
    ) {
        if (eaten > 0f) {
            Box(
                Modifier
                    .weight(eaten)
                    .height(MiniBarHeight)
                    .clip(shape)
                    .background(colors.accent),
            )
        }
        if (draft > 0f) {
            Box(Modifier.weight(draft).height(MiniBarHeight).vytaHatch(colors.hatch, colors.track, shape))
        }
        if (rest > 0f) {
            Box(
                Modifier
                    .weight(rest)
                    .height(MiniBarHeight)
                    .clip(shape)
                    .background(colors.track),
            )
        }
    }
}

@file:Suppress("TooManyFunctions") // small cards of one screen, kept together

package app.vyta.ui.diary

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.LocalResources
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
import app.vyta.shared.weight.WeightEntry
import app.vyta.ui.components.spokenKcal
import app.vyta.ui.components.vytaHatch
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.progress.spokenKg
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

/**
 * Today's weight: not logged, a card with "Записать"; logged, one quiet line with the value that opens the sheet to
 * correct it. Either way the sheet is one tap away, and nothing is saved by looking.
 */
@Composable
internal fun WeightCard(weight: WeightEntry?, onRecord: () -> Unit) {
    if (weight == null) {
        InfoCard {
            Text(
                text = stringResource(R.string.diary_weight_title),
                style = MaterialTheme.typography.titleMedium,
                color = VytaTheme.colors.ink,
                modifier = Modifier.weight(1f),
            )
            PillAction(
                label = stringResource(R.string.diary_weight_action),
                description = stringResource(R.string.diary_weight_description),
                onClick = onRecord,
                tag = DiaryTags.WEIGHT,
            )
        }
    } else {
        val value = formatWeight(weight.weightKg)
        val description =
            stringResource(R.string.diary_weight_logged_description, LocalResources.current.spokenKg(weight.weightKg))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Control)
                    .clickable(role = Role.Button, onClick = onRecord)
                    .semantics(mergeDescendants = true) { contentDescription = description }
                    .padding(horizontal = CardPadding)
                    .testTag(DiaryTags.WEIGHT_LOGGED),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.diary_weight_logged_title),
                style = MaterialTheme.typography.bodyMedium,
                color = VytaTheme.colors.sec,
            )
            Text(
                text = stringResource(R.string.diary_weight_logged_value, value),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
            Icon(
                painter = painterResource(R.drawable.ic_ph_check_circle),
                contentDescription = null,
                tint = VytaTheme.colors.accentText,
                modifier = Modifier.size(IconSize),
            )
        }
    }
}

/** The calm note on a closed past day: one day does not decide the week, the average does. */
@Composable
internal fun WeekCard(day: DiaryDayView) {
    val average = day.weekAverage ?: return
    val plan = day.plan?.kcal ?: return
    InfoCard(modifier = Modifier.testTag(DiaryTags.WEEK_CARD)) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs)) {
            Text(
                text = stringResource(R.string.diary_week_title),
                style = MaterialTheme.typography.titleSmall,
                color = VytaTheme.colors.ink,
            )
            Text(
                text =
                    stringResource(
                        R.string.diary_week_body,
                        NumberFormat.integer(average.averageKcal),
                        NumberFormat.integer(plan),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = VytaTheme.colors.sec,
            )
        }
    }
}

/** "Закрыть день": an outlined row, offered in the evening and on open past days; closing is the user's call. */
@Composable
internal fun CloseDayRow(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = CloseRowHeight)
                .clip(VytaShapes.Card)
                .border(CloseRowBorder, colors.line, VytaShapes.Card)
                .clickable(role = Role.Button, onClick = onClose)
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.Xs)
                .testTag(DiaryTags.CLOSE_DAY),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_check_circle),
            contentDescription = null,
            tint = colors.sec,
            modifier = Modifier.size(CloseIconSize),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.diary_close_day),
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
            )
            Text(
                text = stringResource(R.string.diary_close_day_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
            )
        }
    }
}

/** "День закрыт · 2 090 ккал" with "Открыть снова"; the total follows entries added later. */
@Composable
internal fun ClosedDayRow(
    kcal: Int,
    onReopen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = CloseRowHeight)
                .clip(VytaShapes.Card)
                .background(colors.accentSoft)
                .padding(start = VytaSpacing.L, end = VytaSpacing.Xs, top = VytaSpacing.Xs, bottom = VytaSpacing.Xs)
                .testTag(DiaryTags.CLOSED_DAY),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_check_circle),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(IconSize),
        )
        Text(
            text = stringResource(R.string.diary_closed_text, NumberFormat.integer(kcal)),
            style = MaterialTheme.typography.titleSmall,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Card)
                    .clickable(role = Role.Button, onClick = onReopen)
                    .padding(horizontal = VytaSpacing.M)
                    .testTag(DiaryTags.REOPEN_DAY),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.diary_reopen_day),
                style = MaterialTheme.typography.labelMedium,
                color = colors.accentText,
            )
        }
    }
}

private val CloseRowHeight = 56.dp
private val CloseRowBorder = 1.5.dp
private val CloseIconSize = 24.dp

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
    // A past day reads "Съедено X"; today "Осталось X" or, over the norm, "Сверх нормы X".
    val asFact = !progress.hasGoal || day.isPast
    val figure =
        when {
            asFact -> progress.eatenKcal
            progress.isOverGoal -> progress.overKcal
            else -> progress.remainingKcal
        }
    val label =
        when {
            asFact -> stringResource(R.string.diary_compact_eaten)
            progress.isOverGoal -> stringResource(R.string.diary_compact_over)
            else -> stringResource(R.string.diary_compact_remaining)
        }
    val date = dateText(state.date, state.today)
    val goal = NumberFormat.integer(progress.goalKcal)
    val sub =
        when {
            !progress.hasGoal -> date
            progress.isOverGoal && !day.isPast -> stringResource(R.string.diary_compact_sub_over, goal, date)
            else -> stringResource(R.string.diary_compact_sub, goal, date)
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

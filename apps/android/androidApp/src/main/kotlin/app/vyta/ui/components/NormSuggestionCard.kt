@file:Suppress("TooManyFunctions") // small parts of one card, kept together

package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.presentation.progress.NormEvent
import app.vyta.shared.weight.NormSuggestion
import app.vyta.ui.progress.longDate
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

/** Where the card is shown: the progress screen shows every state, the diary only a proposal, compact. */
enum class NormCardContext { PROGRESS, DIARY }

object NormTags {
    const val CARD = "norm_card"
    const val ACCEPT = "norm_accept"
    const val KEEP = "norm_keep"
    const val DETAILS = "norm_details"
    const val FLOOR_OPTION = "norm_floor_option"
    const val RATE_LINK = "norm_rate_link"
    const val QUIET = "norm_quiet"
    const val WHY = "norm_why"
    const val EFFECT = "norm_effect"
    const val FLOOR_SHEET = "norm_floor_sheet"
    const val FLOOR_KEEP = "norm_floor_keep"
    const val FLOOR_WARNING = "norm_floor_warning"
    const val FLOOR_SET = "norm_floor_set"
    const val DETAILS_SHEET = "norm_details_sheet"
    const val DETAILS_CLOSE = "norm_details_close"
}

private val CardPadding = VytaSpacing.L
private val QuietIconSize = 40.dp
private val QuietGlyphSize = 22.dp
private val CaretSize = 18.dp
private val QuietMinHeight = 64.dp
private val CaretGap = 2.dp

/** The side padding of a VYTA button (see `VytaButtons`); the label gets the rest of its share. */
private val ButtonSidePadding = 24.dp
private const val PRIMARY_WEIGHT = 1.3f
private const val SECONDARY_WEIGHT = 1f

/**
 * The new-norm card. A proposal asks for a decision (accept, keep, or the floor option) and says what accepting does;
 * on the progress screen quiet one-line states (not enough data, next check, fine) take its place, on the diary they
 * do not show at all. Stateless: [onEvent] carries what the user did, [onEditGoal] is the link of a fast pace.
 */
@Composable
fun NormSuggestionCard(
    card: NormCardUi,
    context: NormCardContext,
    accepting: Boolean,
    onEvent: (NormEvent) -> Unit,
    onEditGoal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (card) {
        is NormCardUi.Proposal -> {
            ProposalCard(card, context, accepting, onEvent, onEditGoal, modifier)
        }

        NormCardUi.Loading, NormCardUi.Hidden -> {
            Unit
        }

        else -> {
            if (context == NormCardContext.PROGRESS) QuietCard(card, modifier)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalCard(
    card: NormCardUi.Proposal,
    context: NormCardContext,
    accepting: Boolean,
    onEvent: (NormEvent) -> Unit,
    onEditGoal: () -> Unit,
    modifier: Modifier,
) {
    val s = card.suggestion
    val resources = LocalResources.current
    val colors = VytaTheme.colors
    val diary = context == NormCardContext.DIARY
    val hold = s.isFloorHold()
    // A hold exists only with a below-floor option; its calculated value is the title.
    val holdKcal = s.belowFloor?.kcal.takeIf { hold }
    val description =
        stringResource(
            R.string.norm_card_description,
            NumberFormat.integer(s.proposedKcal),
            NumberFormat.integer(s.previousKcal),
        )
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .padding(start = CardPadding, end = CardPadding, top = VytaSpacing.M, bottom = CardPadding)
                .testTag(NormTags.CARD),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = VytaSpacing.MinTouchTarget),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text =
                    holdKcal?.let { stringResource(R.string.norm_title_floor_hold, NumberFormat.integer(it)) }
                        ?: stringResource(R.string.norm_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                color = colors.ink,
                modifier =
                    Modifier.semantics {
                        heading()
                        contentDescription = description
                    },
            )
            DetailsLink(onClick = { onEvent(NormEvent.OpenDetails) })
        }
        if (!hold) Hero(s)
        Text(
            text = resources.normReason(s),
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.ink,
        )
        if (!diary && !hold) {
            Text(text = resources.normMacros(s), style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        }
        if (!diary) {
            Text(
                text = resources.normWhy(s, GoalsConfig().maxWeeklyChangeKcal.toInt()),
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier = Modifier.testTag(NormTags.WHY),
            )
        }
        if (!diary && s.carbsAreTight()) CarbsNote()
        Buttons(s, hold, accepting, onEvent)
        if (diary) EffectLine(card, s)
        val floor = s.belowFloor
        if (floor != null && !hold) {
            TextLink(
                text = stringResource(R.string.norm_set_below, NumberFormat.integer(floor.kcal)),
                onClick = { onEvent(NormEvent.OpenBelowFloor) },
                tag = NormTags.FLOOR_OPTION,
            )
        }
        if (s.paceIsFast()) {
            TextLink(
                text = stringResource(R.string.norm_rate_link),
                onClick = onEditGoal,
                tag = NormTags.RATE_LINK,
                trailingCaret = true,
            )
        }
    }
}

@Composable
private fun DetailsLink(onClick: () -> Unit) {
    val description = stringResource(R.string.norm_details_description)
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .testTag(NormTags.DETAILS),
        horizontalArrangement = Arrangement.spacedBy(CaretGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.norm_details),
            style = MaterialTheme.typography.labelMedium,
            color = VytaTheme.colors.accentText,
        )
        Icon(
            painter = painterResource(R.drawable.ic_ph_caret_right),
            contentDescription = null,
            tint = VytaTheme.colors.accentText,
            modifier = Modifier.size(CaretSize),
        )
    }
}

/** "2 200 → 2 050 ккал": the old number is struck through and quiet, the new one is the figure of the card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(s: NormSuggestion) {
    val colors = VytaTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = NumberFormat.integer(s.previousKcal),
            style = MaterialTheme.typography.titleLarge.copy(textDecoration = TextDecoration.LineThrough),
            color = colors.sec,
        )
        Text(text = "→", style = MaterialTheme.typography.titleLarge, color = colors.sec)
        Text(
            text = NumberFormat.integer(s.proposedKcal),
            style = MaterialTheme.typography.displayMedium,
            color = colors.ink,
        )
        Text(
            text = stringResource(R.string.norm_from_to_unit),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.sec,
        )
    }
}

@Composable
private fun Buttons(
    s: NormSuggestion,
    hold: Boolean,
    accepting: Boolean,
    onEvent: (NormEvent) -> Unit,
) {
    val keepText = stringResource(R.string.norm_keep, NumberFormat.integer(s.previousKcal))
    val primaryText =
        if (hold) keepText else stringResource(R.string.norm_accept, NumberFormat.integer(s.proposedKcal))
    val secondaryText =
        if (hold) {
            stringResource(R.string.norm_floor_hold_below, NumberFormat.integer(s.belowFloor?.kcal ?: 0))
        } else {
            keepText
        }
    val primary: @Composable (Modifier) -> Unit = { modifier ->
        if (hold) {
            VytaPrimaryButton(
                text = primaryText,
                onClick = { onEvent(NormEvent.Keep) },
                modifier = modifier.testTag(NormTags.KEEP),
            )
        } else {
            VytaPrimaryButton(
                text = primaryText,
                onClick = { onEvent(NormEvent.Accept) },
                enabled = !accepting,
                modifier = modifier.testTag(NormTags.ACCEPT),
            )
        }
    }
    val secondary: @Composable (Modifier) -> Unit = { modifier ->
        if (hold) {
            VytaOutlineButton(
                text = secondaryText,
                onClick = { onEvent(NormEvent.OpenBelowFloor) },
                size = VytaButtonSize.Large,
                modifier = modifier.testTag(NormTags.FLOOR_OPTION),
            )
        } else {
            VytaOutlineButton(
                text = secondaryText,
                onClick = { onEvent(NormEvent.Keep) },
                size = VytaButtonSize.Large,
                enabled = !accepting,
                modifier = modifier.testTag(NormTags.KEEP),
            )
        }
    }
    BoxWithConstraints(modifier = Modifier.padding(top = VytaSpacing.Xs)) {
        val stack = rememberStackButtons(primaryText, secondaryText, constraints.maxWidth)
        if (stack) {
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                primary(Modifier.fillMaxWidth())
                secondary(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                primary(Modifier.weight(PRIMARY_WEIGHT))
                secondary(Modifier.weight(SECONDARY_WEIGHT))
            }
        }
    }
}

/**
 * Side by side only while BOTH labels fit on one line in their share of the row; otherwise one under the other. It is
 * measured, not guessed from the font scale: a 4-digit norm wraps «Принять 2 050 ккал» on a narrow phone at 100 %.
 */
@Composable
private fun rememberStackButtons(
    primaryText: String,
    secondaryText: String,
    rowWidthPx: Int,
): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val primaryStyle = MaterialTheme.typography.labelLarge
    val secondaryStyle = MaterialTheme.typography.labelMedium
    return remember(primaryText, secondaryText, rowWidthPx, density, primaryStyle, secondaryStyle) {
        val padding = with(density) { ButtonSidePadding.toPx() } * 2
        val gap = with(density) { VytaSpacing.S.toPx() }
        val share = PRIMARY_WEIGHT + SECONDARY_WEIGHT
        val primarySlot = (rowWidthPx - gap) * PRIMARY_WEIGHT / share
        val secondarySlot = (rowWidthPx - gap) * SECONDARY_WEIGHT / share
        val primaryWidth = measurer.measure(primaryText, primaryStyle, softWrap = false).size.width + padding
        val secondaryWidth = measurer.measure(secondaryText, secondaryStyle, softWrap = false).size.width + padding
        primaryWidth > primarySlot || secondaryWidth > secondarySlot
    }
}

/** What accepting does to today, in the diary's own terms: "Останется 1 630 из 2 050". */
@Composable
private fun EffectLine(card: NormCardUi.Proposal, s: NormSuggestion) {
    val remaining = card.remainingAfterKcal ?: return
    val norm = NumberFormat.integer(s.proposedKcal)
    Text(
        text =
            if (remaining >= 0) {
                stringResource(R.string.norm_remaining, NumberFormat.integer(remaining), norm)
            } else {
                stringResource(R.string.norm_remaining_over, NumberFormat.integer(-remaining), norm)
            },
        style = MaterialTheme.typography.bodySmall,
        color = VytaTheme.colors.sec,
        modifier = Modifier.testTag(NormTags.EFFECT),
    )
}

@Composable
private fun CarbsNote() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(VytaTheme.colors.surf2)
                .padding(VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_info),
            contentDescription = null,
            tint = VytaTheme.colors.ink,
            modifier = Modifier.size(QuietGlyphSize),
        )
        Text(
            text = stringResource(R.string.norm_carbs_note),
            style = MaterialTheme.typography.bodySmall,
            color = VytaTheme.colors.ink,
        )
    }
}

@Composable
private fun TextLink(
    text: String,
    onClick: () -> Unit,
    tag: String,
    trailingCaret: Boolean = false,
) {
    Row(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = VytaSpacing.Xs)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(CaretGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = VytaTheme.colors.accentText)
        if (trailingCaret) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = VytaTheme.colors.accentText,
                modifier = Modifier.size(CaretSize),
            )
        }
    }
}

/** One calm line: the norm is not being asked about, only explained. */
@Composable
private fun QuietCard(card: NormCardUi, modifier: Modifier) {
    val resources = LocalResources.current
    val colors = VytaTheme.colors
    val (icon, title, sub) =
        when (card) {
            is NormCardUi.Insufficient -> {
                Triple(
                    R.drawable.ic_ph_clock,
                    resources.insufficientTitle(card.reason, card.windowDays),
                    stringResource(R.string.norm_need_later),
                )
            }

            is NormCardUi.NextCheck -> {
                Triple(
                    R.drawable.ic_ph_calendar,
                    stringResource(R.string.norm_next_check, resources.nextCheckDate(card.dueOn)),
                    stringResource(R.string.norm_next_check_sub),
                )
            }

            is NormCardUi.Fine -> {
                Triple(
                    R.drawable.ic_ph_check_circle,
                    stringResource(R.string.norm_fine_with_kcal, NumberFormat.integer(card.normKcal)),
                    stringResource(
                        R.string.norm_fine_sub,
                        resources.longDate(card.checkedOn),
                        resources.longDate(card.nextCheckOn),
                    ),
                )
            }

            else -> {
                Triple(R.drawable.ic_ph_check_circle, stringResource(R.string.norm_fine), "")
            }
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = QuietMinHeight)
                .clip(VytaShapes.Card)
                .background(colors.surf)
                .padding(horizontal = CardPadding, vertical = VytaSpacing.M)
                .semantics(mergeDescendants = true) {}
                .testTag(NormTags.QUIET),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(QuietIconSize).clip(VytaShapes.Button).background(colors.surf2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(QuietGlyphSize),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CaretGap)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            Text(text = sub, style = MaterialTheme.typography.bodySmall, color = colors.sec)
        }
    }
}

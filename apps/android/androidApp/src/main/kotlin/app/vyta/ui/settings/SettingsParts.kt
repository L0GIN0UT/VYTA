@file:Suppress("TooManyFunctions") // small shared building blocks of the settings screens

package app.vyta.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaTopBar
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val IconSize = 24.dp
private val ChevronSize = 20.dp
private val SoonDash = 1.dp
private val RadioSize = 22.dp
private val RadioDot = 10.dp
private val RowMin = 56.dp
private const val STACK_FONT_SCALE = 1.5f

/**
 * A pushed settings screen: top bar with back, a scrolling body (so 200 % font never pushes anything off screen)
 * and an optional [bottom] block that stays above the keyboard and the navigation bar.
 */
@Composable
fun SettingsFrame(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(VytaTheme.colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ).let { if (tag != null) it.testTag(tag) else it },
    ) {
        VytaTopBar(onBack = onBack, title = title)
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    // Without a dock the end of the list must clear the navigation bar itself.
                    .let { if (bottom == null) it.navigationBarsPadding() else it }
                    // Air under the last block, so it never touches the dock's divider.
                    .padding(
                        start = VytaSpacing.Screen,
                        end = VytaSpacing.Screen,
                        top = VytaSpacing.S,
                        bottom = VytaSpacing.L,
                    ),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            content = content,
        )
        if (bottom != null) {
            HorizontalDivider(color = VytaTheme.colors.dockLine)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                        .padding(horizontal = VytaSpacing.Screen, vertical = VytaSpacing.M),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                content = bottom,
            )
        }
    }
}

/**
 * A group heading inside a screen with 16 dp of air above it, inset 16 dp so it starts at 32 dp with the text
 * inside the cards below it (card inset + the card's own text inset).
 */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = VytaTheme.colors.sec,
        modifier =
            modifier
                .padding(
                    start = VytaSpacing.L,
                    end = VytaSpacing.L,
                    top = VytaSpacing.L,
                ).semantics { heading() },
    )
}

/** The white rounded surface the rows of a group sit on. */
@Composable
fun SurfaceCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(VytaShapes.Card).background(VytaTheme.colors.surf),
        content = content,
    )
}

/**
 * One tappable row of a list: optional icon, title with a quieter hint, an optional value and a chevron. [soon]
 * marks a feature that is not there yet: no chevron, a dashed "скоро" tag and a spoken "название — скоро"; the
 * row is not greyed out because it still reads and still opens the "Скоро" explanation.
 */
@Composable
@Suppress("CyclomaticComplexMethod") // icon, hint, value, tag and chevron each switch on the stacked layout
fun NavRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    hint: String? = null,
    value: String? = null,
    soon: Boolean = false,
    chevron: Boolean = true,
    enabled: Boolean = true,
    titleColor: Color = VytaTheme.colors.ink,
    iconTint: Color = VytaTheme.colors.ink,
    horizontalPadding: Dp = VytaSpacing.L,
) {
    val colors = VytaTheme.colors
    val soonDescription = stringResource(R.string.soon_description, title)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = RowMin)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = horizontalPadding, vertical = VytaSpacing.S)
                .let { if (soon) it.semantics { contentDescription = soonDescription } else it },
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // At large fonts the value / "скоро" tag drop under the title and the chevron goes, so the text gets the room;
        // the leading icon stays, it is what the eye finds the row by.
        val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = iconTint, modifier = Modifier.size(IconSize))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = RowTitleStyle(), color = titleColor)
            if (hint != null) Text(text = hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
            if (stacked) {
                if (value != null) Text(text = value, style = MaterialTheme.typography.titleSmall, color = colors.ink)
                if (soon) SoonTag(modifier = Modifier.padding(top = VytaSpacing.Xs))
            }
        }
        if (!stacked) {
            if (value != null) {
                Text(text = value, style = MaterialTheme.typography.titleSmall, color = colors.ink)
            }
            if (soon) SoonTag()
        }
        // Stacked, the chevron is the first thing to go: the text needs the width more than the affordance does.
        if (!soon && chevron && !stacked) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_caret_right),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(ChevronSize),
            )
        }
    }
}

/**
 * Row title that may break a long word at a hyphenation point ("Адми-нистри-рование") instead of gluing it to the
 * edge: automatic hyphenation plus the soft hyphens the long titles carry in their strings.
 */
@Composable
private fun RowTitleStyle(): TextStyle =
    MaterialTheme.typography.titleSmall.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph)

/** The quiet "скоро" tag: 12 sp / 700, dashed outline, secondary text (docs/design-system.md, rule "скоро"). */
@Composable
fun SoonTag(modifier: Modifier = Modifier) {
    val colors = VytaTheme.colors
    Text(
        text = stringResource(R.string.soon_tag),
        style = MaterialTheme.typography.labelSmall,
        color = colors.sec,
        modifier =
            modifier
                .clip(VytaShapes.Chip)
                .border(BorderStroke(SoonDash, colors.hatch), VytaShapes.Chip)
                .padding(horizontal = VytaSpacing.S, vertical = VytaSpacing.Xs)
                .clearAndSetSemantics {},
    )
}

/** A radio-style option card: accent outline when selected, a plain line otherwise (never colour alone: the dot). */
@Composable
fun OptionCard(
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    radio: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VytaTheme.colors
    val border = if (selected) BorderStroke(2.dp, colors.accent) else BorderStroke(1.dp, colors.line)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VytaSpacing.ButtonLarge)
                .clip(VytaShapes.Control)
                .background(if (selected) colors.accentSoft else colors.surf)
                .border(border, VytaShapes.Control)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = VytaSpacing.L, vertical = VytaSpacing.M),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), content = content)
        if (radio) RadioMark(selected)
    }
}

@Composable
fun RadioMark(selected: Boolean) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .size(RadioSize)
                .border(BorderStroke(2.dp, if (selected) colors.accent else colors.line), VytaShapes.Card),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(RadioDot).clip(VytaShapes.Card).background(colors.accent))
        }
    }
}

/** Choices that sit in a row on a normal font and wrap (stack) when the text no longer fits. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChoiceFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        maxItemsInEachRow = 3,
    ) { content() }
}

package app.vyta.ui.restoring

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val BadgeSize = 56.dp
private val BadgeIconSize = 30.dp
private val BarHeight = 6.dp
private const val BAR_FRACTION = 0.4f
private const val BAR_START = -1f
private const val BAR_END = 2.5f
private const val BAR_MILLIS = 1600
private const val FADE_MILLIS = 300

/** Stateless: the first pull after sign-in on a phone without a plan. Texts and states follow the F4 mockups. */
@Composable
fun RestoringDataScreen(
    mode: RestoringDataMode,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val title = stringResource(mode.title())
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal),
                ).testTag(RestoringDataTags.SCREEN)
                .semantics { paneTitle = title },
    ) {
        // The content is centred while it fits and scrolls when it does not (large fonts): a scrolling column has no
        // bounded height to centre in, so it is given at least the height that is available.
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = VytaSpacing.Xxl, vertical = VytaSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xl, Alignment.CenterVertically),
            ) {
                Badge(mode)
                // One polite live region for title and text, so a change (loading -> slow -> failed) is read whole.
                Column(
                    modifier =
                        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(mode.body()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.sec,
                    )
                }
                if (mode.showsProgress()) IndeterminateBar()
            }
        }
        Actions(mode, onRetry, onContinue)
    }
}

/**
 * The bottom dock is laid out in every state (so the content never jumps when the wait gets slow) but is invisible,
 * disabled and absent from the accessibility tree while loading. Its live region announces the buttons appearing.
 */
@Composable
private fun Actions(
    mode: RestoringDataMode,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
) {
    val visible = mode != RestoringDataMode.Loading
    val offersRetry =
        mode == RestoringDataMode.Offline || mode == RestoringDataMode.Failed || mode == RestoringDataMode.Retrying
    val fade: AnimationSpec<Float> =
        if (LocalReduceMotion.current) snap() else tween(FADE_MILLIS, easing = LinearOutSlowInEasing)
    val alpha by animateFloatAsState(if (visible) 1f else 0f, fade, label = "dock")
    Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(
            modifier =
                Modifier
                    .graphicsLayer { this.alpha = alpha }
                    .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        ) {
            HorizontalDivider(color = VytaTheme.colors.dockLine)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VytaSpacing.Screen)
                        .padding(top = VytaSpacing.M, bottom = VytaSpacing.L),
                verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
            ) {
                if (offersRetry) {
                    VytaPrimaryButton(
                        text = stringResource(R.string.restoring_retry),
                        onClick = onRetry,
                        size = VytaButtonSize.Large,
                        busyLabel =
                            if (mode ==
                                RestoringDataMode.Retrying
                            ) {
                                stringResource(R.string.restoring_retrying)
                            } else {
                                null
                            },
                        modifier = Modifier.fillMaxWidth().testTag(RestoringDataTags.RETRY),
                    )
                }
                // Medium with a taller minimum: the label wraps at large font scales instead of being cut off.
                VytaOutlineButton(
                    text = stringResource(R.string.restoring_continue),
                    onClick = onContinue,
                    size = VytaButtonSize.Medium,
                    enabled = visible,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = VytaSpacing.ButtonDock)
                            .testTag(RestoringDataTags.CONTINUE),
                )
            }
        }
    }
}

@Composable
private fun Badge(mode: RestoringDataMode) {
    val colors = VytaTheme.colors
    val progress = mode.showsProgress()
    val background = if (progress) colors.accentSoft else colors.surf2
    val tint =
        when (mode) {
            RestoringDataMode.Failed -> colors.error
            RestoringDataMode.Offline -> colors.sec
            else -> colors.accentText
        }
    Box(
        modifier = Modifier.size(BadgeSize).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(mode.icon()),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(BadgeIconSize),
        )
    }
}

/**
 * A bar sliding along the track. With animations removed it is the same accent segment, centred and at rest, fully
 * opaque: a faded accent would fall under the 3:1 contrast of a graphic element on the track.
 */
@Composable
private fun IndeterminateBar() {
    val colors = VytaTheme.colors
    val reduced = LocalReduceMotion.current
    val position: State<Float> =
        if (reduced) {
            remember { mutableFloatStateOf(0f) }
        } else {
            rememberInfiniteTransition(label = "restoring").animateFloat(
                initialValue = BAR_START,
                targetValue = BAR_END,
                animationSpec =
                    infiniteRepeatable(tween(BAR_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Restart),
                label = "bar",
            )
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .clip(CircleShape)
                .background(colors.track)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }
                .drawBehind {
                    val radius = CornerRadius(size.height / 2)
                    val barWidth = size.width * BAR_FRACTION
                    if (reduced) {
                        val x = (size.width - barWidth) / 2
                        drawRoundRect(colors.accent, Offset(x, 0f), Size(barWidth, size.height), radius)
                    } else {
                        drawRoundRect(
                            colors.accent,
                            Offset(position.value * barWidth, 0f),
                            Size(barWidth, size.height),
                            radius,
                        )
                    }
                },
    )
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RestoringLoadingPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Loading, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RestoringSlowPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Slow, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RestoringOfflinePreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Offline, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RestoringFailedPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Failed, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun RestoringRetryingPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Retrying, onRetry = {}, onContinue = {}) }
}

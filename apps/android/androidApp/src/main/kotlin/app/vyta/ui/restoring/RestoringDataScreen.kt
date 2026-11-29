package app.vyta.ui.restoring

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.ui.components.VytaButtonSize
import app.vyta.ui.components.VytaOutlineButton
import app.vyta.ui.components.VytaPrimaryButton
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

/** Stateless: the first pull after sign-in on a phone without a plan. Texts and states follow the F4 mockups. */
@Composable
fun RestoringDataScreen(
    mode: RestoringDataMode,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val inProgress = mode == RestoringDataMode.Loading || mode == RestoringDataMode.Slow
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.bg)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal),
                ).testTag(RestoringDataTags.SCREEN),
    ) {
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VytaSpacing.Xxl),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xl, Alignment.CenterVertically),
        ) {
            Badge(mode)
            Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
                Text(
                    text = stringResource(mode.title()),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(mode.body()),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.sec,
                )
            }
            if (inProgress) IndeterminateBar()
        }
        Actions(mode, onRetry, onContinue)
    }
}

@Composable
private fun Actions(
    mode: RestoringDataMode,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
) {
    if (mode == RestoringDataMode.Loading) return
    Column {
        HorizontalDivider(color = VytaTheme.colors.dockLine)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VytaSpacing.Screen)
                    .padding(top = VytaSpacing.M, bottom = VytaSpacing.L),
            verticalArrangement = Arrangement.spacedBy(VytaSpacing.S),
        ) {
            if (mode == RestoringDataMode.Offline || mode == RestoringDataMode.Failed) {
                VytaPrimaryButton(
                    text = stringResource(R.string.restoring_retry),
                    onClick = onRetry,
                    size = VytaButtonSize.Large,
                    modifier = Modifier.fillMaxWidth().testTag(RestoringDataTags.RETRY),
                )
            }
            VytaOutlineButton(
                text = stringResource(R.string.restoring_continue),
                onClick = onContinue,
                size = VytaButtonSize.Dock,
                modifier = Modifier.fillMaxWidth().testTag(RestoringDataTags.CONTINUE),
            )
        }
    }
}

@Composable
private fun Badge(mode: RestoringDataMode) {
    val colors = VytaTheme.colors
    val progress = mode == RestoringDataMode.Loading || mode == RestoringDataMode.Slow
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

/** A bar sliding along the track; with animations removed it is a static, full-width soft bar. */
@Composable
private fun IndeterminateBar() {
    val colors = VytaTheme.colors
    val description = stringResource(R.string.restoring_title_loading)
    val reduced = LocalReduceMotion.current
    val position: State<Float> =
        if (reduced) {
            remember { mutableFloatStateOf(0f) }
        } else {
            rememberInfiniteTransition(label = "restoring").animateFloat(
                initialValue = BAR_START,
                targetValue = BAR_END,
                animationSpec =
                    infiniteRepeatable(tween(BAR_MILLIS, easing = LinearOutSlowInEasing), RepeatMode.Restart),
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
                .semantics {
                    contentDescription = description
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                }.drawBehind {
                    val radius = CornerRadius(size.height / 2)
                    if (reduced) {
                        drawRoundRect(colors.accentSoft, Offset.Zero, size, radius)
                    } else {
                        val barWidth = size.width * BAR_FRACTION
                        val x = position.value * barWidth
                        drawRoundRect(colors.accent, Offset(x, 0f), Size(barWidth, size.height), radius)
                    }
                },
    )
}

@VytaPreviews
@Composable
private fun RestoringLoadingPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Loading, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@Composable
private fun RestoringSlowPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Slow, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@Composable
private fun RestoringOfflinePreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Offline, onRetry = {}, onContinue = {}) }
}

@VytaPreviews
@Composable
private fun RestoringFailedPreview() {
    VytaTheme { RestoringDataScreen(RestoringDataMode.Failed, onRetry = {}, onContinue = {}) }
}

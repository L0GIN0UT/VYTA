package app.vyta.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.LocalReduceMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme

private val DraftBorder = 1.5.dp
private val CardPaddingTop = 12.dp
private val CardPaddingStart = 12.dp
private val CardPaddingEnd = 8.dp
private val CardPaddingBottom = 14.dp
private val CardGap = 10.dp
private val SpinnerSize = 26.dp
private val SkeletonHeight = 28.dp
private val SkeletonGap = 6.dp
private val SkeletonWidths = listOf(96.dp, 84.dp, 56.dp)
private val StatusTextSize = 14.sp

private const val SPIN_MILLIS = 1100
private const val PULSE_MILLIS = 1600
private const val PULSE_MIN_ALPHA = 0.45f
private const val PULSE_STAGGER_MILLIS = 200
private const val FULL_TURN = 360f
private const val REDUCED_ALPHA = 0.7f

/** An item recognized from a photo. [spokenText] avoids symbols ("~", "≈") that screen readers read aloud. */
data class VytaDraftItem(
    val text: String,
    val spokenText: String = text,
)

/** Lifecycle of a photo draft shown in the diary. */
sealed interface VytaDraftState {
    /** The model is still working; the user may cancel or leave the app. */
    data class Processing(
        val status: String,
        val cancelLabel: String,
        val hint: String,
        val onCancel: () -> Unit,
    ) : VytaDraftState

    /** Recognition finished; the user has to review before it counts as confirmed data. */
    data class Ready(
        val summary: String,
        val summarySpoken: String,
        val actionLabel: String,
        val items: List<VytaDraftItem>,
        val onReview: () -> Unit,
    ) : VytaDraftState
}

/**
 * Photo draft card. Always dashed and grey-worded, so it is visibly "in progress" and never looks like
 * confirmed data. [VytaDraftState.Processing] shows a spinner tile, pulsing skeleton chips and a text
 * "cancel" action inside a polite live region; [VytaDraftState.Ready] shows the draft items and an accent
 * "review" action (the card itself is the tap target). With animations disabled the motion is static.
 */
@Composable
fun VytaDraftMealCard(
    title: String,
    time: String,
    state: VytaDraftState,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val base =
        modifier
            .fillMaxWidth()
            .clip(VytaShapes.Card)
            .background(colors.surf)
            .vytaDashedBorder(colors.hatch, VytaShapes.Card, DraftBorder)
    when (state) {
        is VytaDraftState.Processing -> {
            Column(
                modifier =
                    base
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(CardPaddingStart, CardPaddingTop, CardPaddingEnd, CardPaddingBottom),
                verticalArrangement = Arrangement.spacedBy(CardGap),
            ) { ProcessingContent(title, time, state) }
        }

        is VytaDraftState.Ready -> {
            Column(
                modifier =
                    base
                        .clickable(onClickLabel = state.actionLabel, role = Role.Button, onClick = state.onReview)
                        .padding(CardPaddingStart + VytaSpacing.Xs, CardPaddingTop, CardPaddingEnd, CardPaddingBottom),
                verticalArrangement = Arrangement.spacedBy(CardGap),
            ) { ReadyContent(title, time, state) }
        }
    }
}

@Composable
private fun ReadyContent(
    title: String,
    time: String,
    state: VytaDraftState.Ready,
) {
    val colors = VytaTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            MealTitle(title, time)
            Text(
                text = state.summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.sec,
                modifier = Modifier.semantics { contentDescription = state.summarySpoken },
            )
        }
        DraftActionPill(state.actionLabel)
    }
    if (state.items.isNotEmpty()) {
        VytaChipRow { state.items.forEach { VytaDraftChip(it.text, spokenText = it.spokenText) } }
    }
}

@Composable
private fun ProcessingContent(
    title: String,
    time: String,
    state: VytaDraftState.Processing,
) {
    val colors = VytaTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(VytaSpacing.MinTouchTarget).clip(VytaShapes.Control).background(colors.surf2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ph_spinner),
                contentDescription = null,
                tint = colors.sec,
                modifier = Modifier.size(SpinnerSize).rotate(spinnerAngle()),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            MealTitle(title, time)
            Text(
                text = state.status,
                style =
                    MaterialTheme.typography.bodyMedium.copy(
                        fontSize = StatusTextSize,
                        fontWeight = FontWeight.SemiBold,
                    ),
                color = colors.ink,
            )
        }
        Box(
            modifier =
                Modifier
                    .heightIn(min = VytaSpacing.MinTouchTarget)
                    .clip(VytaShapes.Card)
                    .clickable(role = Role.Button, onClick = state.onCancel)
                    .padding(horizontal = VytaSpacing.M),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = state.cancelLabel, style = MaterialTheme.typography.labelMedium, color = colors.accentText)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(SkeletonGap)) {
        SkeletonWidths.forEachIndexed { index, width ->
            Box(
                modifier =
                    Modifier
                        .width(width)
                        .heightIn(min = SkeletonHeight)
                        .alpha(skeletonAlpha(index * PULSE_STAGGER_MILLIS))
                        .clip(VytaShapes.Chip)
                        .background(colors.surf2),
            )
        }
    }
    Text(text = state.hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
}

@Composable
private fun spinnerAngle(): Float {
    if (LocalReduceMotion.current) return 0f
    val angle by rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = FULL_TURN,
        animationSpec = infiniteRepeatable(tween(SPIN_MILLIS, easing = LinearEasing)),
        label = "angle",
    )
    return angle
}

@Composable
private fun skeletonAlpha(delayMillis: Int): Float {
    if (LocalReduceMotion.current) return REDUCED_ALPHA
    val alpha by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = PULSE_MIN_ALPHA,
        targetValue = PULSE_MIN_ALPHA,
        animationSpec =
            infiniteRepeatable(
                animation =
                    keyframes {
                        durationMillis = PULSE_MILLIS
                        PULSE_MIN_ALPHA at 0
                        1f at PULSE_MILLIS / 2
                        PULSE_MIN_ALPHA at PULSE_MILLIS
                    },
                repeatMode = RepeatMode.Restart,
                initialStartOffset = StartOffset(delayMillis),
            ),
        label = "alpha",
    )
    return alpha
}

@VytaPreviews
@Composable
private fun DraftMealCardPreview() {
    VytaPreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(VytaSpacing.S)) {
            VytaDraftMealCard(
                title = "Обед",
                time = "13:15",
                state =
                    VytaDraftState.Processing(
                        status = "Распознаём фото…",
                        cancelLabel = "Отменить",
                        hint = "обычно до минуты · можно закрыть приложение, мы напишем, когда будет готово",
                        onCancel = {},
                    ),
            )
            VytaDraftMealCard(
                title = "Обед",
                time = "13:15",
                state =
                    VytaDraftState.Ready(
                        summary = "черновик по фото ≈ 490 ккал",
                        summarySpoken = "черновик по фото, около 490 килокалорий",
                        actionLabel = "Проверить",
                        items =
                            listOf(
                                VytaDraftItem("гречка ~150 г", "гречка, около 150 граммов"),
                                VytaDraftItem("курица ~140 г", "курица, около 140 граммов"),
                                VytaDraftItem("масло?", "возможно, масло"),
                            ),
                        onReview = {},
                    ),
            )
        }
    }
}

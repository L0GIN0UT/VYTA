package app.vyta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vyta.R
import app.vyta.ui.preview.VytaPreviewSurface
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaPulse
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.rememberVytaPulse
import app.vyta.ui.theme.rememberVytaSpinAngle

private val DraftBorder = 1.5.dp
private val ActionPillPadding = 16.dp
private val SpinnerSize = 26.dp
private val SkeletonHeight = 28.dp
private val SkeletonGap = 6.dp
private val SkeletonWidths = listOf(96.dp, 84.dp, 56.dp)
private val StatusTextSize = 14.sp
private val CancelPadding = 12.dp

// Paddings and gaps are taken from the processing / diary mockups, which differ per state.
private val ProcessingPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 8.dp, bottom = 14.dp)
private val ReadyPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 12.dp)
private val ProcessingGap = 10.dp
private val ReadyGap = 8.dp

/** Pulse stagger between skeleton chips, as a fraction of the 1.6 s period (0.2 s). */
private const val SKELETON_STAGGER = 0.125f

/** An item recognized from a photo. [spokenText] avoids symbols ("~", "≈") that screen readers read aloud. */
@Immutable
data class VytaDraftItem(
    val text: String,
    val spokenText: String = text,
)

/** Lifecycle of a photo draft shown in the diary. */
sealed interface VytaDraftState {
    /**
     * The model is still working; the user may cancel or leave the app.
     *
     * @param cancelDescription click label that names what is cancelled ("Отменить распознавание обеда").
     */
    data class Processing(
        val status: String,
        val cancelLabel: String = "",
        val cancelDescription: String = "",
        val hint: String,
        val onCancel: (() -> Unit)? = null,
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
 * "cancel" action; [VytaDraftState.Ready] shows the draft items and an accent "review" action (the card
 * itself is the tap target). With animations disabled the motion is static.
 *
 * The status line is one stable node with a polite live region in both states, so the transition
 * Processing -> Ready is announced ("черновик по фото, около 490 килокалорий").
 */
@Composable
fun VytaDraftMealCard(
    title: String,
    time: String,
    state: VytaDraftState,
    modifier: Modifier = Modifier,
) {
    val colors = VytaTheme.colors
    val frame =
        modifier
            .fillMaxWidth()
            .clip(VytaShapes.Card)
            .background(colors.surf)
            .vytaDashedBorder(colors.hatch, VytaShapes.Card, DraftBorder)
    val interactive =
        when (state) {
            is VytaDraftState.Ready -> {
                frame.clickable(onClickLabel = state.actionLabel, role = Role.Button, onClick = state.onReview)
            }

            is VytaDraftState.Processing -> {
                frame
            }
        }
    val processing = state is VytaDraftState.Processing
    Column(
        modifier = interactive.padding(if (processing) ProcessingPadding else ReadyPadding),
        verticalArrangement = Arrangement.spacedBy(if (processing) ProcessingGap else ReadyGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(VytaSpacing.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state is VytaDraftState.Processing) SpinnerTile()
            Column(modifier = Modifier.weight(1f)) {
                MealTitle(title, time)
                StatusLine(state)
            }
            when (state) {
                is VytaDraftState.Processing -> state.onCancel?.let { CancelAction(state, it) }
                is VytaDraftState.Ready -> DraftActionPill(state.actionLabel)
            }
        }
        when (state) {
            is VytaDraftState.Processing -> {
                SkeletonChips()
                Text(text = state.hint, style = MaterialTheme.typography.bodySmall, color = colors.sec)
            }

            is VytaDraftState.Ready -> {
                if (state.items.isNotEmpty()) {
                    VytaChipRow { state.items.forEach { VytaDraftChip(it.text, spokenText = it.spokenText) } }
                }
            }
        }
    }
}

/** Same call site for both states, so the live region keeps its node and announces the change. */
@Composable
private fun StatusLine(state: VytaDraftState) {
    val colors = VytaTheme.colors
    val processing = state is VytaDraftState.Processing
    val text =
        when (state) {
            is VytaDraftState.Processing -> state.status
            is VytaDraftState.Ready -> state.summary
        }
    val spoken =
        when (state) {
            is VytaDraftState.Processing -> state.status
            is VytaDraftState.Ready -> state.summarySpoken
        }
    Text(
        text = text,
        style =
            if (processing) {
                MaterialTheme.typography.bodyMedium.copy(fontSize = StatusTextSize, fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodySmall
            },
        color = if (processing) colors.ink else colors.sec,
        modifier =
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = spoken
            },
    )
}

@Composable
private fun SpinnerTile() {
    val colors = VytaTheme.colors
    val angle = rememberVytaSpinAngle()
    Box(
        modifier = Modifier.size(VytaSpacing.MinTouchTarget).clip(VytaShapes.Control).background(colors.surf2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ph_spinner),
            contentDescription = null,
            tint = colors.sec,
            // Read in the draw phase: no recomposition per frame.
            modifier = Modifier.size(SpinnerSize).graphicsLayer { rotationZ = angle.value },
        )
    }
}

@Composable
private fun CancelAction(state: VytaDraftState.Processing, onCancel: () -> Unit) {
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .clickable(onClickLabel = state.cancelDescription, role = Role.Button, onClick = onCancel)
                .padding(horizontal = CancelPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = state.cancelLabel,
            style = MaterialTheme.typography.labelMedium,
            color = VytaTheme.colors.accentText,
        )
    }
}

@Composable
private fun SkeletonChips() {
    val pulse: VytaPulse = rememberVytaPulse()
    Row(
        modifier = Modifier.clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(SkeletonGap),
    ) {
        SkeletonWidths.forEachIndexed { index, width ->
            Box(
                modifier =
                    Modifier
                        .width(width)
                        .heightIn(min = SkeletonHeight)
                        .graphicsLayer { alpha = pulse.alpha(index * SKELETON_STAGGER) }
                        .clip(VytaShapes.Chip)
                        .background(VytaTheme.colors.surf2),
            )
        }
    }
}

/** Accent pill used as the visual call to action of a draft card (the card itself is the tap target). */
@Composable
internal fun DraftActionPill(label: String) {
    val colors = VytaTheme.colors
    Box(
        modifier =
            Modifier
                .heightIn(min = VytaSpacing.MinTouchTarget)
                .clip(VytaShapes.Card)
                .background(colors.accent)
                .padding(horizontal = ActionPillPadding)
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.onAccent)
    }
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
                        cancelDescription = "Отменить распознавание обеда",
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

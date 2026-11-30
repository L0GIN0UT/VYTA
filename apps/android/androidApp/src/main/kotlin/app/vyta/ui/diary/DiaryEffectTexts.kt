package app.vyta.ui.diary

import android.content.res.Resources
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiaryEffect
import app.vyta.shared.presentation.diary.DiaryFailure
import app.vyta.shared.presentation.diary.DiaryUndo
import app.vyta.ui.mealedit.toSnack
import app.vyta.ui.theme.LocalReduceMotion

/** Text of a diary effect. Undo is carried by the effect itself, so the screen only dispatches it. */
internal fun DiaryEffect.toSpec(resources: Resources, undo: (DiaryUndo) -> Unit): SnackSpec =
    when (this) {
        is DiaryEffect.Undoable -> undoable(resources, this.undo) { undo(this.undo) }
        DiaryEffect.NothingToRepeat -> SnackSpec(resources.getString(R.string.diary_snack_nothing_to_repeat))
        is DiaryEffect.Failed -> SnackSpec(resources.getString(reason.messageRes()))
    }

private fun undoable(
    resources: Resources,
    undo: DiaryUndo,
    onUndo: () -> Unit,
): SnackSpec =
    when (undo) {
        is DiaryUndo.Water -> {
            SnackSpec(
                resources.getString(R.string.diary_snack_water),
                resources.getString(R.string.action_undo),
                confirmed = true,
                onAction = onUndo,
            )
        }

        is DiaryUndo.Repeated -> {
            SnackSpec(
                resources.getString(R.string.diary_snack_repeated, NumberFormat.integer(undo.kcal)),
                resources.getString(R.string.action_undo),
                confirmed = true,
                onAction = onUndo,
            )
        }

        is DiaryUndo.FromEditor -> {
            undo.undo.toSnack(resources, onUndo)
        }
    }

private fun DiaryFailure.messageRes(): Int =
    when (this) {
        DiaryFailure.WATER -> R.string.diary_snack_failed_water
        DiaryFailure.REPEAT -> R.string.diary_snack_failed_repeat
        DiaryFailure.UNDO -> R.string.diary_snack_failed_undo
        DiaryFailure.COMPLETE -> R.string.diary_snack_failed_complete
    }

private const val APPEAR_MILLIS = 150
private val SlideDistance = 8.dp

/** The compact summary fades and slides 8 dp in 150 ms; with animations off it only cross-fades (instantly). */
@Composable
internal fun CompactSummaryHost(visible: Boolean, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val distance = with(LocalDensity.current) { SlideDistance.roundToPx() }
    AnimatedVisibility(
        visible = visible,
        enter =
            if (reduce) {
                fadeIn(snap())
            } else {
                fadeIn(tween(APPEAR_MILLIS)) + slideInVertically(tween(APPEAR_MILLIS)) { -distance }
            },
        exit =
            if (reduce) {
                fadeOut(snap())
            } else {
                fadeOut(tween(APPEAR_MILLIS)) + slideOutVertically(tween(APPEAR_MILLIS)) { -distance }
            },
    ) {
        content()
    }
}

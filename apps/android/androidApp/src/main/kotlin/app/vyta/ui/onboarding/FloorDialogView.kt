package app.vyta.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.onboarding.FloorDialog
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.preview.VytaPhonePreviews
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaSpacing
import app.vyta.ui.theme.VytaTheme
import kotlin.math.abs

/** A floor norm within this many kg per week of zero reads as "holds the weight", never as "−0". */
private const val HOLD_THRESHOLD_KG = 0.05

/**
 * The requested norm is below the calorie floor. The floor is the safe default (primary); a lower norm can be kept
 * only above the absolute minimum (neutral outline, never a danger style); "Изменить темп" returns to the goal step.
 */
@Composable
internal fun FloorDialogView(dialog: FloorDialog, onEvent: (OnboardingEvent) -> Unit) {
    val floor = NumberFormat.integer(dialog.floorKcal)
    val limit =
        if (dialog.floorIsBmr) {
            stringResource(R.string.floor_limit_bmr, floor)
        } else {
            stringResource(R.string.floor_limit_fixed, floor)
        }
    val limits =
        if (dialog.hard) {
            stringResource(R.string.floor_limit_hard, NumberFormat.integer(dialog.hardMinKcal)) + " " + limit
        } else {
            limit
        }
    val bodyRes =
        when (dialog.goal) {
            GoalChoice.CUT -> R.string.floor_body_cut
            GoalChoice.GAIN -> R.string.floor_body_gain
            GoalChoice.MAINTAIN -> R.string.floor_body_maintain
        }
    val title =
        when {
            dialog.hard -> R.string.floor_title_hard
            dialog.floorIsBmr -> R.string.floor_title_bmr
            else -> R.string.floor_title_soft
        }
    VytaConfirmDialog(
        title = stringResource(title),
        message =
            stringResource(
                bodyRes,
                NumberFormat.integer(dialog.tdeeKcal),
                paceText(abs(dialog.requestedKgPerWeek)),
                NumberFormat.integer(dialog.requestedKcal),
                limits,
            ),
        onDismiss = { onEvent(OnboardingEvent.FloorDismiss) },
        icon = R.drawable.ic_ph_info,
        primary =
            VytaDialogAction(
                stringResource(R.string.floor_choose, floor),
            ) { onEvent(OnboardingEvent.FloorChoose) },
        secondary =
            if (dialog.hard) {
                null
            } else {
                VytaDialogAction(stringResource(R.string.floor_keep, NumberFormat.integer(dialog.requestedKcal))) {
                    onEvent(OnboardingEvent.FloorKeep)
                }
            },
        cancel = VytaDialogAction(stringResource(R.string.floor_change_pace)) { onEvent(OnboardingEvent.FloorDismiss) },
        body = { FloorComparison(dialog) },
    )
}

/** What the floor norm does to the weight, in words that fit the sign: a loss, or "holds or slowly grows". */
@Composable
private fun FloorComparison(dialog: FloorDialog) {
    val colors = VytaTheme.colors
    val loss = dialog.floorKgPerWeek < -HOLD_THRESHOLD_KG
    val grow = dialog.floorKgPerWeek > HOLD_THRESHOLD_KG
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VytaShapes.Control)
                .background(colors.surf2)
                .padding(VytaSpacing.M),
        verticalArrangement = Arrangement.spacedBy(VytaSpacing.Xs),
    ) {
        Text(
            text = stringResource(R.string.floor_compare_label, NumberFormat.integer(dialog.floorKcal)),
            style = MaterialTheme.typography.bodySmall,
            color = colors.sec,
        )
        Text(
            text =
                when {
                    loss -> stringResource(R.string.floor_compare_loss, paceText(abs(dialog.floorKgPerWeek)))
                    grow -> stringResource(R.string.floor_compare_grow, paceText(dialog.floorKgPerWeek))
                    else -> stringResource(R.string.floor_compare_hold)
                },
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}

@Suppress("MagicNumber")
private fun sampleDialog(
    hard: Boolean,
    goal: GoalChoice = GoalChoice.CUT,
    floorKgPerWeek: Double = -0.6,
) = FloorDialog(
    requestedKcal = if (hard) 840 else 1_050,
    floorKcal = 1_210,
    hardMinKcal = 1_000,
    goal = goal,
    hard = hard,
    floorIsBmr = true,
    tdeeKcal = 1_874,
    requestedKgPerWeek = -0.75,
    floorKgPerWeek = floorKgPerWeek,
)

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun FloorSoftPreview() {
    VytaTheme { FloorDialogView(sampleDialog(hard = false)) {} }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun FloorHardPreview() {
    VytaTheme { FloorDialogView(sampleDialog(hard = true)) {} }
}

@VytaPreviews
@VytaPhonePreviews
@Composable
private fun FloorAboveTdeePreview() {
    VytaTheme { FloorDialogView(sampleDialog(hard = true, floorKgPerWeek = 0.1)) {} }
}

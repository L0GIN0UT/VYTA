package app.vyta.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.onboarding.FloorDialog
import app.vyta.shared.presentation.onboarding.OnboardingEvent
import app.vyta.ui.components.VytaConfirmDialog
import app.vyta.ui.components.VytaDialogAction
import app.vyta.ui.preview.VytaPreviews
import app.vyta.ui.theme.VytaTheme
import kotlin.math.abs

/** Absolute minimum shown in the "we do not offer less" sentence; mirrors `GoalsConfig.hardMinKcal`. */
private const val HARD_MIN_KCAL = 1_000

/**
 * The requested norm is below the calorie floor. The floor is the safe default (primary); a lower norm can be kept
 * only above the absolute minimum; "Изменить темп" returns to the goal step.
 */
@Composable
internal fun FloorDialogView(dialog: FloorDialog, onEvent: (OnboardingEvent) -> Unit) {
    val floor = NumberFormat.integer(dialog.floorKcal)
    val limit =
        if (dialog.floorIsBmr) {
            stringResource(
                R.string.floor_limit_bmr,
                floor,
            )
        } else {
            stringResource(R.string.floor_limit_fixed, floor)
        }
    val limits =
        if (dialog.hard) {
            stringResource(
                R.string.floor_limit_hard,
                NumberFormat.integer(HARD_MIN_KCAL),
            ) + " " + limit
        } else {
            limit
        }
    val body =
        stringResource(
            R.string.floor_body,
            NumberFormat.integer(dialog.tdeeKcal),
            paceText(abs(dialog.requestedKgPerWeek)),
            NumberFormat.integer(dialog.requestedKcal),
            limits,
        )
    val compare = stringResource(R.string.floor_compare, floor, paceText(abs(dialog.floorKgPerWeek)))
    VytaConfirmDialog(
        title = stringResource(if (dialog.hard) R.string.floor_title_hard else R.string.floor_title_soft),
        message = "$body\n\n$compare",
        onDismiss = { onEvent(OnboardingEvent.FloorDismiss) },
        primary =
            VytaDialogAction(
                stringResource(R.string.floor_choose, floor),
            ) { onEvent(OnboardingEvent.FloorChoose) },
        destructive =
            if (dialog.hard) {
                null
            } else {
                VytaDialogAction(stringResource(R.string.floor_keep, NumberFormat.integer(dialog.requestedKcal))) {
                    onEvent(OnboardingEvent.FloorKeep)
                }
            },
        cancel = VytaDialogAction(stringResource(R.string.floor_change_pace)) { onEvent(OnboardingEvent.FloorDismiss) },
    )
}

private fun sampleDialog(hard: Boolean) =
    FloorDialog(
        requestedKcal = if (hard) 840 else 1_050,
        floorKcal = 1_210,
        hard = hard,
        floorIsBmr = true,
        tdeeKcal = 1_874,
        requestedKgPerWeek = -0.75,
        floorKgPerWeek = -0.6,
    )

@VytaPreviews
@Composable
private fun FloorSoftPreview() {
    VytaTheme { FloorDialogView(sampleDialog(hard = false)) {} }
}

@VytaPreviews
@Composable
private fun FloorHardPreview() {
    VytaTheme { FloorDialogView(sampleDialog(hard = true)) {} }
}

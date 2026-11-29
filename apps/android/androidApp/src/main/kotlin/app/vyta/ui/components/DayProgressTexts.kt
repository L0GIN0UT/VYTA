package app.vyta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat

// Text selection for the day hero: label, figure, trailing footer text and the spoken summary.

internal fun heroLabel(progress: DayProgress, isToday: Boolean): Int =
    when {
        !progress.hasGoal -> {
            if (isToday) R.string.day_progress_no_goal_label else R.string.day_progress_no_goal_label_past
        }

        progress.isOverGoal -> {
            R.string.day_progress_over_label
        }

        else -> {
            if (isToday) R.string.day_progress_remaining_label else R.string.day_progress_remaining_label_past
        }
    }

internal fun heroValue(progress: DayProgress): Int =
    when {
        !progress.hasGoal -> progress.eatenKcal
        progress.isOverGoal -> progress.overKcal
        else -> progress.remainingKcal
    }

@Composable
internal fun trailingText(
    progress: DayProgress,
    pending: VytaPendingMeal?,
    hasDraft: Boolean,
    caption: String?,
): String? =
    when {
        pending != null -> pending.footer
        progress.isOverGoal -> stringResource(R.string.day_progress_plan, NumberFormat.integer(progress.goalKcal))
        hasDraft -> stringResource(R.string.day_progress_draft, NumberFormat.integer(progress.draftKcal))
        else -> caption
    }

@Composable
internal fun spokenSummary(progress: DayProgress, pending: VytaPendingMeal?): String {
    val goalText = NumberFormat.integer(progress.goalKcal)
    val eaten = spokenKcal(progress.eatenKcal)
    val hasDraft = progress.draftKcal > 0
    val draft = spokenKcal(progress.draftKcal)
    return when {
        !progress.hasGoal -> {
            stringResource(R.string.day_progress_description_no_goal, eaten)
        }

        pending != null -> {
            stringResource(R.string.day_progress_description_pending, eaten, pending.spoken)
        }

        progress.isOverGoal -> {
            val over = spokenKcal(progress.overKcal)
            if (hasDraft) {
                stringResource(R.string.day_progress_description_over_draft, eaten, goalText, over, draft)
            } else {
                stringResource(R.string.day_progress_description_over, eaten, goalText, over)
            }
        }

        hasDraft -> {
            stringResource(
                R.string.day_progress_description_draft,
                spokenKcal(progress.remainingKcal),
                goalText,
                eaten,
                draft,
            )
        }

        else -> {
            stringResource(R.string.day_progress_description, spokenKcal(progress.remainingKcal), goalText, eaten)
        }
    }
}

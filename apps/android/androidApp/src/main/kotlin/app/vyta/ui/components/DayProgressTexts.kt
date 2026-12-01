package app.vyta.ui.components

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat

// Text selection for the day hero: label, figure, trailing footer text and the spoken summary.

internal fun heroLabel(
    progress: DayProgress,
    isToday: Boolean,
    @StringRes remainingLabel: Int = R.string.day_progress_remaining_label,
): Int =
    when {
        !progress.hasGoal -> {
            if (isToday) R.string.day_progress_no_goal_label else R.string.day_progress_no_goal_label_past
        }

        // A past day reads as a fact, "Съедено X из N": nothing is left to plan on it.
        !isToday -> {
            R.string.day_progress_no_goal_label_past
        }

        progress.isOverGoal -> {
            R.string.day_progress_over_label
        }

        else -> {
            remainingLabel
        }
    }

internal fun heroValue(progress: DayProgress, isToday: Boolean = true): Int =
    when {
        !progress.hasGoal || !isToday -> progress.eatenKcal
        progress.isOverGoal -> progress.overKcal
        else -> progress.remainingKcal
    }

/** The line under a past day's figure: how far the day was from the norm, in words. */
@Composable
internal fun pastDifferenceText(progress: DayProgress): String? =
    when {
        !progress.hasGoal -> {
            null
        }

        progress.isOverGoal -> {
            stringResource(R.string.day_progress_past_over, NumberFormat.integer(progress.overKcal))
        }

        else -> {
            stringResource(R.string.day_progress_past_under, NumberFormat.integer(progress.remainingKcal))
        }
    }

/** Right-hand footer text; the pending-meal footer has its own line and is not part of it. */
@Composable
internal fun trailingText(
    progress: DayProgress,
    hasDraft: Boolean,
    caption: String?,
): String? =
    when {
        progress.isOverGoal -> stringResource(R.string.day_progress_plan, NumberFormat.integer(progress.goalKcal))
        hasDraft -> stringResource(R.string.day_progress_draft, NumberFormat.integer(progress.draftKcal))
        else -> caption
    }

@Composable
internal fun spokenSummary(
    progress: DayProgress,
    pending: List<VytaPendingMeal>,
    isToday: Boolean = true,
): String {
    val goalText = NumberFormat.integer(progress.goalKcal)
    val eaten = spokenKcal(progress.eatenKcal)
    val hasDraft = progress.draftKcal > 0
    val draft = spokenKcalGenitive(progress.draftKcal)
    val pendingSpoken = pending.joinToString(stringResource(R.string.day_progress_join)) { it.spoken }
    return when {
        !progress.hasGoal -> stringResource(R.string.day_progress_description_no_goal, eaten)

        // A past day is read as a fact, exactly as the screen shows it: "Съедено X из N, на Y меньше/сверх нормы".
        !isToday -> pastSummary(progress, eaten)

        progress.isOverGoal -> overSummary(progress, goalText, eaten, draft, hasDraft, pendingSpoken)

        else -> remainingSummary(progress, goalText, eaten, draft, hasDraft, pendingSpoken)
    }
}

@Composable
private fun pastSummary(progress: DayProgress, eaten: String): String {
    val goal = spokenKcalGenitive(progress.goalKcal)
    return if (progress.isOverGoal) {
        stringResource(R.string.day_progress_description_past_over, eaten, goal, spokenKcal(progress.overKcal))
    } else {
        stringResource(R.string.day_progress_description_past_under, eaten, goal, spokenKcal(progress.remainingKcal))
    }
}

@Composable
@Suppress("LongParameterList") // spoken fragments of one sentence
private fun overSummary(
    progress: DayProgress,
    goalText: String,
    eaten: String,
    draft: String,
    hasDraft: Boolean,
    pendingSpoken: String,
): String {
    val over = spokenKcal(progress.overKcal)
    return when {
        pendingSpoken.isNotEmpty() -> {
            stringResource(R.string.day_progress_description_over_pending, eaten, goalText, over, pendingSpoken)
        }

        hasDraft -> {
            stringResource(R.string.day_progress_description_over_draft, eaten, goalText, over, draft)
        }

        else -> {
            stringResource(R.string.day_progress_description_over, eaten, goalText, over)
        }
    }
}

@Composable
@Suppress("LongParameterList") // spoken fragments of one sentence
private fun remainingSummary(
    progress: DayProgress,
    goalText: String,
    eaten: String,
    draft: String,
    hasDraft: Boolean,
    pendingSpoken: String,
): String {
    val remaining =
        pluralStringResource(
            R.plurals.spoken_remaining_kcal,
            progress.remainingKcal,
            NumberFormat.integer(progress.remainingKcal),
        )
    return when {
        pendingSpoken.isNotEmpty() -> {
            stringResource(R.string.day_progress_description_pending, remaining, goalText, eaten, pendingSpoken)
        }

        hasDraft -> {
            stringResource(R.string.day_progress_description_draft, remaining, goalText, eaten, draft)
        }

        else -> {
            stringResource(R.string.day_progress_description, remaining, goalText, eaten)
        }
    }
}

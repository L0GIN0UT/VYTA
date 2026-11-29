package app.vyta.shared.format

import kotlin.math.max

/**
 * Geometry and totals for the diary day bar.
 *
 * Remaining kcal count only confirmed entries; photo drafts are shown as a separate hatched segment
 * and never reduce "remaining" (they are unconfirmed data).
 *
 * Within the plan, fractions are relative to max(goal, eaten + draft) so the segments always fit the bar.
 * Over the plan, the bar is split into the planned part ([eatenFraction] = goal / eaten) and the excess
 * ([overFraction]); drafts are not drawn then (they stay in the textual footer).
 * Without a goal ([hasGoal] = false) the bar is empty and the state is never "over".
 */
data class DayProgress(
    val goalKcal: Int,
    val eatenKcal: Int,
    val draftKcal: Int,
    val remainingKcal: Int,
    val eatenFraction: Double,
    val draftFraction: Double,
    val overFraction: Double,
) {
    val hasGoal: Boolean get() = goalKcal > 0

    val isOverGoal: Boolean get() = hasGoal && remainingKcal < 0

    /** Kcal above the plan, 0 when within it or without a goal. */
    val overKcal: Int get() = if (isOverGoal) -remainingKcal else 0

    companion object {
        fun of(
            goalKcal: Int,
            eatenKcal: Int,
            draftKcal: Int,
        ): DayProgress {
            val goal = max(goalKcal, 0)
            val eaten = max(eatenKcal, 0)
            val draft = max(draftKcal, 0)
            val remaining = if (goal == 0) 0 else goal - eaten
            val denominator = max(goal, eaten + draft)
            val planned = if (remaining < 0) goal.toDouble() / eaten else 0.0
            return when {
                goal == 0 -> {
                    DayProgress(goal, eaten, draft, remaining, 0.0, 0.0, 0.0)
                }

                remaining < 0 -> {
                    DayProgress(goal, eaten, draft, remaining, planned, 0.0, 1.0 - planned)
                }

                else -> {
                    DayProgress(
                        goalKcal = goal,
                        eatenKcal = eaten,
                        draftKcal = draft,
                        remainingKcal = remaining,
                        eatenFraction = eaten.toDouble() / denominator,
                        draftFraction = draft.toDouble() / denominator,
                        overFraction = 0.0,
                    )
                }
            }
        }
    }
}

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
 * ([overFraction]); a draft is not drawn in the bar then ([draftFraction] = 0) but stays in [draftKcal],
 * so the UI can still mention it in text.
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
        /** Inputs are clamped to this value so sums can never overflow Int (no real day comes close). */
        const val MAX_KCAL = 100_000

        fun of(
            goalKcal: Int,
            eatenKcal: Int,
            draftKcal: Int,
        ): DayProgress {
            val goal = goalKcal.coerceIn(0, MAX_KCAL)
            val eaten = eatenKcal.coerceIn(0, MAX_KCAL)
            val draft = draftKcal.coerceIn(0, MAX_KCAL)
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

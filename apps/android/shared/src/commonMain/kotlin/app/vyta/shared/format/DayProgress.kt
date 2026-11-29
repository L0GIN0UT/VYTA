package app.vyta.shared.format

import kotlin.math.max

/**
 * Geometry and totals for the diary day bar.
 *
 * Remaining kcal count only confirmed entries; photo drafts are shown as a separate hatched segment
 * and never reduce "remaining" (they are unconfirmed data).
 * Fractions are relative to max(goal, eaten + draft) so the segments always fit the bar.
 */
data class DayProgress(
    val goalKcal: Int,
    val eatenKcal: Int,
    val draftKcal: Int,
    val remainingKcal: Int,
    val eatenFraction: Double,
    val draftFraction: Double,
) {
    val isOverGoal: Boolean get() = remainingKcal < 0

    /** Kcal above the plan, 0 when within it. */
    val overKcal: Int get() = if (isOverGoal) -remainingKcal else 0

    companion object {
        fun of(
            goalKcal: Int,
            eatenKcal: Int,
            draftKcal: Int,
        ): DayProgress {
            val eaten = max(eatenKcal, 0)
            val draft = max(draftKcal, 0)
            val goal = max(goalKcal, 0)
            val denominator = max(goal, eaten + draft)
            val eatenFraction = if (goal == 0 || denominator == 0) 0.0 else eaten.toDouble() / denominator
            val draftFraction = if (goal == 0 || denominator == 0) 0.0 else draft.toDouble() / denominator
            return DayProgress(
                goalKcal = goal,
                eatenKcal = eaten,
                draftKcal = draft,
                remainingKcal = goal - eaten,
                eatenFraction = eatenFraction,
                draftFraction = draftFraction,
            )
        }
    }
}

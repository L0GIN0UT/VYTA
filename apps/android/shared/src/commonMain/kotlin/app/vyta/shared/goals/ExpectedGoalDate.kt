package app.vyta.shared.goals

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Estimated date on which [targetKg] is reached from [currentKg] at a constant [rateKgPerWeek] (negative for a
 * cut). It is an ESTIMATE of a straight line: real weight changes are noisy and the adaptive TDEE will move
 * the rate. The result counts whole weeks, rounded up.
 *
 * Returns null when there is no meaningful date: a zero rate (maintain), a rate pointing away from the target,
 * non-finite input, or a date further than [MAX_WEEKS] ahead. Returns [today] when already at the target.
 */
object ExpectedGoalDate {
    /** Ten years: beyond this a straight-line forecast says nothing and the date would overflow for tiny rates. */
    const val MAX_WEEKS = 520

    private const val DAYS_PER_WEEK = 7

    /** Absorbs binary floating-point noise so that an exact whole number of weeks is not rounded up. */
    private const val EPSILON = 1e-9

    operator fun invoke(
        currentKg: Double,
        targetKg: Double,
        rateKgPerWeek: Double,
        today: LocalDate,
    ): LocalDate? {
        if (!currentKg.isFinite() || !targetKg.isFinite() || !rateKgPerWeek.isFinite()) return null
        val diff = targetKg - currentKg
        val reachable = rateKgPerWeek != 0.0 && (diff == 0.0 || (diff < 0.0) == (rateKgPerWeek < 0.0))
        val weeks = if (reachable) ceil(abs(diff) / abs(rateKgPerWeek) - EPSILON).coerceAtLeast(0.0) else Double.NaN
        return when {
            weeks.isNaN() || weeks > MAX_WEEKS -> null
            else -> today.plus(DatePeriod(days = weeks.toInt() * DAYS_PER_WEEK))
        }
    }
}

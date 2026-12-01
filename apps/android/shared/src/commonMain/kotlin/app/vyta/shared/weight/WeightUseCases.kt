package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.common.today
import app.vyta.shared.goals.BodyProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlin.math.floor

/** `DomainError.Invalid.field` values of [LogWeight]. */
object WeightField {
    const val WEIGHT = "weight"
    const val DATE = "date"
}

/** Weigh-in step in kg (spec 3.4: "кг с шагом 0.1"). */
private const val WEIGHT_STEP_KG = 0.1
private const val STEPS_PER_KG = 1.0 / WEIGHT_STEP_KG
private const val HALF = 0.5

/**
 * Nearest 0.1 kg, half rounded up on the binary value of [kg]: 82.25 is exact in binary and gives 82.3, while 82.35
 * is stored as 82.3499... and gives 82.3. The stored value is what the UI shows.
 */
internal fun roundToStep(kg: Double): Double = floor(kg * STEPS_PER_KG + HALF) / STEPS_PER_KG

/**
 * Records the weigh-in of [date] (one per day: a second one replaces the first, a deleted day is revived).
 * The weight must be finite and within the body-weight bounds after rounding to 0.1 kg; the date may not be
 * in the future and not before 2000-01-01 (the server's plausibility window).
 */
class LogWeight(
    private val weights: WeightRepository,
    private val clock: AppClock,
) {
    suspend operator fun invoke(date: LocalDate, weightKg: Double): DomainResult<WeightEntry> {
        val rounded = if (weightKg.isFinite()) roundToStep(weightKg) else Double.NaN
        return when {
            !rounded.isFinite() || rounded < BodyProfile.MIN_WEIGHT_KG || rounded > BodyProfile.MAX_WEIGHT_KG -> {
                invalid(WeightField.WEIGHT)
            }

            date > clock.today() || date < MIN_WEIGH_IN_DATE -> {
                invalid(WeightField.DATE)
            }

            else -> {
                DomainResult.Success(weights.upsert(date, rounded))
            }
        }
    }

    companion object {
        val MIN_WEIGH_IN_DATE = LocalDate(2000, 1, 1)
        const val STEP_KG = WEIGHT_STEP_KG
    }
}

/** Deletes the weigh-in of [date] (a tombstone that syncs); NotFound when the day has none. */
class DeleteWeight(
    private val weights: WeightRepository,
) {
    suspend operator fun invoke(date: LocalDate): DomainResult<Unit> =
        if (weights.delete(date)) DomainResult.Success(Unit) else notFound("weight_entry", date.toString())
}

/** The weigh-in of one day (or null), live: the diary shows it on its weight card. */
class ObserveWeightOn(
    private val weights: WeightRepository,
) {
    operator fun invoke(date: LocalDate): Flow<WeightEntry?> =
        weights.observeAll().map { all -> all.firstOrNull { it.date == date } }.distinctUntilChanged()
}

/** The weigh-in history, oldest first, and its smoothed trend (one implementation shared by every chart). */
class ObserveWeights(
    private val weights: WeightRepository,
) {
    operator fun invoke(): Flow<List<WeightEntry>> = weights.observeAll()
}

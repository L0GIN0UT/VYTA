package app.vyta.shared.goals

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** A weigh-in. [day] is an epoch-day index, [minuteOfDay] orders weigh-ins within a day. */
data class WeighIn(
    val day: Int,
    val minuteOfDay: Int,
    val weightKg: Double,
)

data class TrendPoint(
    val day: Int,
    val trendKg: Double,
)

object WeightTrend {
    /**
     * Time-aware EMA over days that have a weigh-in:
     * `trend_t = trend_prev + alphaEff * (w_t - trend_prev)`, `alphaEff = 1 - (1 - alpha)^gapDays`, where
     * gapDays (>= 1) is the number of days since the previous weigh-in. With daily weigh-ins this is the
     * plain EMA; sparse weigh-ins are not under-weighted. The earliest weigh-in of each day is used; the
     * first trend value equals the first weight. Missing days are not filled. Result is sorted by day.
     */
    fun compute(weighIns: List<WeighIn>, alpha: Double = GoalsConfig().trendAlpha): List<TrendPoint> {
        val dailyFirst =
            weighIns
                .groupBy { it.day }
                .map { (day, list) -> day to list.minBy { it.minuteOfDay }.weightKg }
                .sortedBy { it.first }
        val result = ArrayList<TrendPoint>(dailyFirst.size)
        var trend = 0.0
        var previousDay = 0
        dailyFirst.forEachIndexed { i, (day, weight) ->
            if (i == 0) {
                trend = weight
            } else {
                val alphaEff = 1.0 - (1.0 - alpha).pow(day - previousDay)
                trend += alphaEff * (weight - trend)
            }
            previousDay = day
            result += TrendPoint(day, trend)
        }
        return result
    }
}

/** One diary day: total intake and whether the user marked it as complete. Duplicates per day are merged. */
data class DiaryDay(
    val day: Int,
    val intakeKcal: Double,
    val markedComplete: Boolean,
)

sealed interface InsufficientReason {
    data class WindowTooShort(
        val availableDays: Int,
        val requiredDays: Int,
    ) : InsufficientReason

    data class TooFewWeighIns(
        val found: Int,
        val required: Int,
    ) : InsufficientReason

    data class TooFewCompleteDays(
        val found: Int,
        val required: Int,
    ) : InsufficientReason

    /** The first weigh-in is too recent for the EMA to have settled: [availableDays] of history before the window. */
    data class TrendWarmingUp(
        val availableDays: Int,
        val requiredDays: Int,
    ) : InsufficientReason

    /** The in-window weigh-ins span only [spanDays] days. */
    data class WeighInSpanTooShort(
        val spanDays: Int,
        val requiredDays: Int,
    ) : InsufficientReason
}

sealed interface TdeeResult {
    /**
     * [tdeeNew] is unrounded (feed it back as the next previous TDEE); [tdeeNewKcal] is rounded to an
     * integer. [proposedTargetKcal] is `tdeeNew + delta` after the floor check, rounded to the nearest 10.
     *
     * [requiresConfirmation] is true when the proposal was floor-clamped, below-floor was explicitly
     * allowed, the BMR bound overrode the weekly limit, or the target moves by more than the weekly limit;
     * auto-accept must be disabled for that week.
     */
    data class Updated(
        val tdeeObserved: Double,
        val tdeeNew: Double,
        val tdeeNewKcal: Int,
        val dailyDeltaKcal: Double,
        val proposedTargetKcal: Int,
        val warnings: List<PlanWarning>,
        val limitedByWeeklyChange: Boolean,
        val limitedByBmrRange: Boolean,
        val bmrBoundOverrodeWeeklyLimit: Boolean,
        val requiresConfirmation: Boolean,
        /** Evidence of the window, for the "why" line: mean kcal of the complete days (unrounded). */
        val avgIntakeKcal: Double,
        /** Trend weight on the first and the last in-window weigh-in day. */
        val trendStartKg: Double,
        val trendEndKg: Double,
        val completeDays: Int,
        /** Distinct days with a weigh-in inside the window. */
        val weighInsInWindow: Int,
        /**
         * Days between the first and the last in-window weigh-in (often 12-13 of a 14-day window): the span
         * [tdeeObserved] divides the trend change by, so `tdeeObserved = avgIntakeKcal - (trendEndKg - trendStartKg)
         * x kcalPerKg / trendSpanDays` can be checked from what the user is shown.
         */
        val trendSpanDays: Int,
        /** The expenditure the plan had before this check, and the smoothed value before the safety limits. */
        val tdeePrevious: Double,
        val tdeeSmoothed: Double,
    ) : TdeeResult

    /** The norm stays unchanged; [reason] is shown to the user. */
    data class Insufficient(
        val reason: InsufficientReason,
    ) : TdeeResult

    data class Invalid(
        val error: InputError,
    ) : TdeeResult
}

object AdaptiveTdee {
    /**
     * A single day above this is treated as a data error (also the bound [IntakeHistory] filters with). A heuristic
     * bound for input mistakes ("12 480 ккал" typed for 1 248), not a physiological limit.
     */
    const val MAX_INTAKE_KCAL = 15000.0
    private const val EPS = 1e-9

    /**
     * Weekly recompute (spec 3.1, steps 2-7).
     *
     * Window = days [windowEndDay - N + 1, windowEndDay]; entries outside it are ignored for counting and
     * averaging (weigh-ins before the window still feed the EMA, later ones are dropped). [weighIns] should
     * hold the full history up to the window end. Trend at the first/last in-window weigh-in day are
     * trend_start/trend_end and `days` is the distance between them. avg_intake is the mean over complete
     * days in the window (diary rows of the same day are summed; complete when any is marked or the sum is
     * >= completeDayMinKcal).
     *
     * [bmr] must be recomputed by the caller from the CURRENT trend weight and age. [previousTargetKcal] is
     * the currently active target (required).
     *
     * Checks: invalid input -> [TdeeResult.Invalid]; then window length, weigh-ins (distinct days), complete
     * days -> [TdeeResult.Insufficient]. Clamping: weekly change +-150 around [previousTdee] first, then the
     * [BMR*1.1, BMR*2.5] range. The safety range WINS over the weekly limit: if it moves the result by more
     * than 150 from [previousTdee], `bmrBoundOverrodeWeeklyLimit` and `requiresConfirmation` are set.
     * The proposal then goes through the floor policy (see [decideTarget]); rounding happens only at the end.
     */
    @Suppress("LongParameterList", "LongMethod", "ReturnCount", "CyclomaticComplexMethod")
    fun recompute(
        weighIns: List<WeighIn>,
        diary: List<DiaryDay>,
        windowEndDay: Int,
        previousTdee: Double,
        bmr: Double,
        sex: Sex,
        rateKgPerWeek: Double,
        previousTargetKcal: Int,
        allowBelowFloor: Boolean = false,
        config: GoalsConfig = GoalsConfig(),
    ): TdeeResult {
        validate(weighIns, diary, previousTdee, bmr, rateKgPerWeek)?.let { return TdeeResult.Invalid(it) }

        val windowStart = windowEndDay - config.windowDays + 1
        val inWindow = windowStart..windowEndDay
        val windowWeighIns = weighIns.filter { it.day in inWindow }
        val windowDiary =
            diary
                .filter { it.day in inWindow }
                .groupBy { it.day }
                .map { (day, rows) -> DiaryDay(day, rows.sumOf { it.intakeKcal }, rows.any { it.markedComplete }) }

        val firstDataDay = (windowWeighIns.map { it.day } + windowDiary.map { it.day }).minOrNull()
        val available = if (firstDataDay == null) 0 else windowEndDay - firstDataDay + 1
        if (available < config.minWindowDays) {
            return TdeeResult.Insufficient(InsufficientReason.WindowTooShort(available, config.minWindowDays))
        }

        val weighInDays = windowWeighIns.map { it.day }.distinct().sorted()
        if (weighInDays.size < config.minWeighIns) {
            return TdeeResult.Insufficient(InsufficientReason.TooFewWeighIns(weighInDays.size, config.minWeighIns))
        }

        val completeDays = windowDiary.filter { it.markedComplete || it.intakeKcal >= config.completeDayMinKcal }
        if (completeDays.size < config.minCompleteDays) {
            return TdeeResult.Insufficient(
                InsufficientReason.TooFewCompleteDays(completeDays.size, config.minCompleteDays),
            )
        }

        val trend =
            WeightTrend
                .compute(weighIns.filter { it.day <= windowEndDay }, config.trendAlpha)
                .associate { it.day to it.trendKg }
        val startDay = weighInDays.first()
        val endDay = weighInDays.last()
        val days = endDay - startDay // >= 1: distinct days and minWeighIns >= 2
        val trendDelta = trend.getValue(endDay) - trend.getValue(startDay)

        val avgIntake = completeDays.sumOf { it.intakeKcal } / completeDays.size
        val observed = avgIntake - trendDelta * config.kcalPerKg / days

        val smoothed = config.previousTdeeWeight * previousTdee + (1.0 - config.previousTdeeWeight) * observed
        val stepLimited =
            smoothed.coerceIn(
                previousTdee - config.maxWeeklyChangeKcal,
                previousTdee + config.maxWeeklyChangeKcal,
            )
        val finalTdee =
            stepLimited.coerceIn(
                bmr * config.tdeeMinBmrMultiplier,
                bmr * config.tdeeMaxBmrMultiplier,
            )
        val overrode = abs(finalTdee - previousTdee) > config.maxWeeklyChangeKcal + EPS

        val delta = config.dailyDelta(rateKgPerWeek)
        val decision = decideTarget(finalTdee + delta, sex, bmr, allowBelowFloor, config)
        val previousTarget = previousTargetKcal
        val bigTargetMove = abs(decision.targetKcal - previousTarget) > config.maxWeeklyChangeKcal + EPS

        return TdeeResult.Updated(
            tdeeObserved = observed,
            tdeeNew = finalTdee,
            tdeeNewKcal = finalTdee.roundToInt(),
            dailyDeltaKcal = delta,
            proposedTargetKcal = decision.targetKcal,
            warnings = decision.warnings,
            limitedByWeeklyChange = differsMaterially(smoothed, stepLimited),
            limitedByBmrRange = differsMaterially(stepLimited, finalTdee),
            bmrBoundOverrodeWeeklyLimit = overrode,
            requiresConfirmation = decision.warnings.isNotEmpty() || overrode || bigTargetMove,
            avgIntakeKcal = avgIntake,
            trendStartKg = trend.getValue(startDay),
            trendEndKg = trend.getValue(endDay),
            completeDays = completeDays.size,
            weighInsInWindow = weighInDays.size,
            trendSpanDays = days,
            tdeePrevious = previousTdee,
            tdeeSmoothed = smoothed,
        )
    }

    private fun validate(
        weighIns: List<WeighIn>,
        diary: List<DiaryDay>,
        previousTdee: Double,
        bmr: Double,
        rate: Double,
    ): InputError? =
        when {
            !bmr.isFinite() || bmr <= 0.0 -> {
                InputError.BMR
            }

            !previousTdee.isFinite() || previousTdee <= 0.0 -> {
                InputError.PREVIOUS_TDEE
            }

            !rate.isFinite() -> {
                InputError.RATE
            }

            weighIns.any { !it.weightKg.isInRange(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG) } -> {
                InputError.WEIGH_IN
            }

            diary.any { !it.intakeKcal.isInRange(0.0, MAX_INTAKE_KCAL) } -> {
                InputError.INTAKE
            }

            else -> {
                null
            }
        }
}

package app.vyta.shared.goals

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
     * EMA over days that have a weigh-in: trend_t = trend_prev + alpha * (w_t - trend_prev).
     * The earliest weigh-in of each day is used; the first trend value equals the first weight.
     * Missing days are not filled. Result is sorted by day.
     */
    fun compute(weighIns: List<WeighIn>, alpha: Double = GoalsConfig().trendAlpha): List<TrendPoint> {
        val dailyFirst =
            weighIns
                .groupBy { it.day }
                .map { (day, list) -> day to list.minBy { it.minuteOfDay }.weightKg }
                .sortedBy { it.first }
        val result = ArrayList<TrendPoint>(dailyFirst.size)
        var trend = 0.0
        dailyFirst.forEachIndexed { i, (day, weight) ->
            trend = if (i == 0) weight else trend + alpha * (weight - trend)
            result += TrendPoint(day, trend)
        }
        return result
    }
}

/** One diary day: total intake and whether the user marked it as complete. */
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
}

sealed interface TdeeResult {
    /**
     * [tdeeNew] is unrounded (feed it back as the next previous TDEE); [tdeeNewKcal] and
     * [proposedTargetKcal] = round(tdeeNew + delta) are rounded to integers.
     */
    data class Updated(
        val tdeeObserved: Double,
        val tdeeNew: Double,
        val tdeeNewKcal: Int,
        val dailyDeltaKcal: Double,
        val proposedTargetKcal: Int,
        val limitedByWeeklyChange: Boolean,
        val limitedByBmrRange: Boolean,
    ) : TdeeResult

    /** The norm stays unchanged; [reason] is shown to the user. */
    data class Insufficient(
        val reason: InsufficientReason,
    ) : TdeeResult
}

object AdaptiveTdee {
    /**
     * Weekly recompute (spec 3.1, steps 2-7).
     *
     * Window = days [windowEndDay - N + 1, windowEndDay]. [weighIns] should hold the full history up to
     * the window end so the EMA is continuous; the trend at the first/last in-window weigh-in day are
     * trend_start/trend_end and `days` is the distance between those two days. avg_intake is the mean over
     * the complete days in the window (incomplete days would understate intake). A day is complete when
     * marked complete or intake >= completeDayMinKcal.
     *
     * Checks run in order: window length (from the earliest in-window data day), weigh-ins, complete days.
     * Clamping order: weekly change +-150 around [previousTdee] first, then the [BMR*1.1, BMR*2.5] range,
     * which always wins. Rounding happens only in the output integers.
     */
    @Suppress("LongParameterList", "ReturnCount")
    fun recompute(
        weighIns: List<WeighIn>,
        diary: List<DiaryDay>,
        windowEndDay: Int,
        previousTdee: Double,
        bmr: Double,
        rateKgPerWeek: Double,
        config: GoalsConfig = GoalsConfig(),
    ): TdeeResult {
        val windowStart = windowEndDay - config.windowDays + 1
        val inWindow = windowStart..windowEndDay
        val windowWeighIns = weighIns.filter { it.day in inWindow }
        val windowDiary = diary.filter { it.day in inWindow }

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
        val trendStart = trend.getValue(startDay)
        val trendEnd = trend.getValue(endDay)
        val days = endDay - startDay

        val avgIntake = completeDays.sumOf { it.intakeKcal } / completeDays.size
        val observed = avgIntake - (trendEnd - trendStart) * config.kcalPerKg / days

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

        val delta = config.dailyDelta(rateKgPerWeek)
        return TdeeResult.Updated(
            tdeeObserved = observed,
            tdeeNew = finalTdee,
            tdeeNewKcal = finalTdee.roundToInt(),
            dailyDeltaKcal = delta,
            proposedTargetKcal = (finalTdee + delta).roundToInt(),
            limitedByWeeklyChange = differsMaterially(smoothed, stepLimited),
            limitedByBmrRange = differsMaterially(stepLimited, finalTdee),
        )
    }
}

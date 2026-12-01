package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.today
import app.vyta.shared.goals.AdaptiveTdee
import app.vyta.shared.goals.Bmr
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.MacroSplit
import app.vyta.shared.goals.PlanCalculator
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.TdeeResult
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.goals.WeightTrend
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.math.roundToInt

/** The norm is reviewed at most once a week: after a plan was saved or a proposal was dismissed (spec 3.1, step 6). */
const val NORM_REVIEW_INTERVAL_DAYS = 7

/** Weigh-ins further apart than this start a new weighing run (the trend warm-up does not carry over). */
private const val MAX_RUN_GAP_DAYS = 7

/** Targets are shown and saved to the nearest 10 kcal. */
private const val ROUND_KCAL = 10

/**
 * The weekly adaptive-TDEE check (docs/product-spec.md 3.1, ADR-0015). It reads the weigh-ins, the diary and the
 * current plan, runs the pure [AdaptiveTdee.recompute] and answers with a [NormSuggestionState]. It writes nothing:
 * the result is a proposal that only [AcceptNormSuggestion] turns into a plan.
 *
 * - Due once [NORM_REVIEW_INTERVAL_DAYS] days passed since the latest of the plan's start and the last dismissal.
 * - The window ends YESTERDAY: today's diary is still being filled in and would pull the average down.
 * - BMR is recomputed from the trend weight at the window end and today's age.
 * - The plan's `tdee` is the previous TDEE; its `kcalTarget` and pace are kept. The plan's `belowFloorConfirmed` is
 *   NOT inherited: a proposal never goes below the calorie floor on its own. When the floor applied, the proposal
 *   also carries [NormSuggestion.belowFloor], the calculated value, which only an explicit confirmation can accept.
 * - The trend must have warmed up (first-ever weigh-in at least [GoalsConfig.trendWarmUpDays] before the window) and
 *   the in-window weigh-ins must span [GoalsConfig.minWeighInSpanDays] days, otherwise the answer is
 *   [NormSuggestionState.Insufficient].
 * - Macro grams come from [MacroSplit] (the same function as the initial plan) for the proposed kcal and the trend
 *   weight; a negative-carbs situation and a pace above the safe share of the weight are surfaced as warnings.
 * - A result equal to the current target (to 10 kcal) is [NormSuggestionState.Unchanged]: the plan, and with it
 *   the stored TDEE, stays as it is.
 */
class SuggestNorm(
    private val profiles: ProfileRepository,
    private val weights: WeightRepository,
    private val intake: IntakeHistory,
    private val reviews: NormReviewStore,
    private val clock: AppClock,
    private val config: GoalsConfig = GoalsConfig(),
) {
    suspend operator fun invoke(): NormSuggestionState {
        val today = clock.today()
        val profile = profiles.observeProfile().first()
        val plan = profiles.observePlanFor(today).first()
        return if (profile == null || plan == null) NormSuggestionState.NoPlan else evaluate(today, profile, plan)
    }

    @Suppress("ReturnCount")
    private suspend fun evaluate(
        today: LocalDate,
        profile: UserProfile,
        plan: SavedPlan,
    ): NormSuggestionState {
        val since = listOfNotNull(plan.validFrom, reviews.lastDismissedOn()).max()
        val dueOn = since.plus(DatePeriod(days = NORM_REVIEW_INTERVAL_DAYS))
        // An undone accept puts the proposal back at once, whatever the date of the restored plan.
        if (today < dueOn && !reviews.isReopenedFor(plan.id, plan.updatedAt)) return NormSuggestionState.NotDue(dueOn)

        val windowEnd = today.minus(DatePeriod(days = 1))
        val windowStart = windowEnd.minus(DatePeriod(days = config.windowDays - 1))
        val entries = weights.entriesUpTo(windowEnd)
        val weighIns = entries.map { it.toWeighIn() }
        val trendKg =
            WeightTrend.compute(weighIns, config.trendAlpha).lastOrNull()?.trendKg
                ?: return NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(0, config.minWeighIns))

        val bmr = Bmr.mifflinStJeor(profile.sex, profile.ageOn(today), profile.heightCm, trendKg)
        val diary = intake.days(windowStart, windowEnd)

        fun recompute(allowBelowFloor: Boolean) =
            AdaptiveTdee.recompute(
                weighIns = weighIns,
                diary = diary,
                windowEndDay = windowEnd.epochDay(),
                previousTdee = plan.tdee,
                bmr = bmr,
                sex = profile.sex,
                rateKgPerWeek = plan.rateKgPerWeek,
                previousTargetKcal = plan.kcalTarget,
                allowBelowFloor = allowBelowFloor,
                config = config,
            )

        val result = recompute(allowBelowFloor = false)
        return when (result) {
            is TdeeResult.Insufficient -> {
                NormSuggestionState.Insufficient(result.reason)
            }

            is TdeeResult.Invalid -> {
                NormSuggestionState.Invalid
            }

            is TdeeResult.Updated -> {
                dataQualityGap(entries, windowStart)?.let { NormSuggestionState.Insufficient(it) }
                    ?: proposal(
                        result,
                        plan,
                        today,
                        windowStart to windowEnd,
                        bmr,
                        trendKg,
                        profile.updatedAt,
                        profile.sex,
                        belowFloor = {
                            val free = recompute(allowBelowFloor = true)
                            belowFloorOption(result, free, plan, trendKg, profile.sex, bmr)
                        },
                    )
            }
        }
    }

    /** Warm-up of the EMA and span of the in-window weigh-ins; null when the data is good enough. */
    private fun dataQualityGap(entries: List<WeightEntry>, windowStart: LocalDate): InsufficientReason? {
        val inWindow = entries.filter { it.date >= windowStart }.map { it.date.toEpochDays() }
        // No weigh-in in the window: nothing to warm up from (the pure check normally catches this first).
        val runStart =
            currentRunStart(entries, windowStart)
                ?: return InsufficientReason.TrendWarmingUp(0, config.trendWarmUpDays)
        val warmUpDays = windowStart.toEpochDays() - runStart.toEpochDays()
        val spanDays = inWindow.max() - inWindow.min()
        return when {
            warmUpDays < config.trendWarmUpDays -> {
                InsufficientReason.TrendWarmingUp(maxOf(0L, warmUpDays).toInt(), config.trendWarmUpDays)
            }

            spanDays < config.minWeighInSpanDays -> {
                InsufficientReason.WeighInSpanTooShort(spanDays.toInt(), config.minWeighInSpanDays)
            }

            else -> {
                null
            }
        }
    }

    /**
     * Start of the weighing run that leads into the window: from the first in-window weigh-in walk back while the gap
     * to the previous weigh-in is at most [MAX_RUN_GAP_DAYS]. An old lone weigh-in followed by a long silence does not
     * warm the EMA up: it would only be a stale starting value. Null when no weigh-in lies in the window.
     */
    private fun currentRunStart(entries: List<WeightEntry>, windowStart: LocalDate): LocalDate? {
        val firstInWindow = entries.indexOfFirst { it.date >= windowStart }
        if (firstInWindow < 0) return null
        var start = entries[firstInWindow].date
        for (i in firstInWindow - 1 downTo 0) {
            if (start.toEpochDays() - entries[i].date.toEpochDays() > MAX_RUN_GAP_DAYS) break
            start = entries[i].date
        }
        return start
    }

    @Suppress("LongParameterList")
    private fun proposal(
        result: TdeeResult.Updated,
        plan: SavedPlan,
        today: LocalDate,
        window: Pair<LocalDate, LocalDate>,
        bmr: Double,
        trendKg: Double,
        profileUpdatedAt: Long,
        sex: Sex,
        belowFloor: () -> BelowFloorOption?,
    ): NormSuggestionState {
        val floorOption = if (floorApplied(result)) belowFloor() else null
        // A plan that already sits on the floor while the data calls for less is not "unchanged": the user may
        // choose the lower value explicitly, so the proposal stays reachable (ADR-0015).
        if (result.proposedTargetKcal == plan.kcalTarget && floorOption == null) {
            return NormSuggestionState.Unchanged(plan.kcalTarget, today)
        }
        return run {
            val split = MacroSplit.of(result.proposedTargetKcal, roundToStep(trendKg), plan.macros, config)
            val extraWarnings =
                listOfNotNull(split.warning, PlanCalculator.rateWarning(trendKg, plan.rateKgPerWeek, config))
            NormSuggestionState.Proposal(
                NormSuggestion(
                    basedOnPlanId = plan.id,
                    basedOnPlanUpdatedAt = plan.updatedAt,
                    basedOnProfileUpdatedAt = profileUpdatedAt,
                    effectiveFrom = today,
                    previousKcal = plan.kcalTarget,
                    proposedKcal = result.proposedTargetKcal,
                    proteinG = split.proteinG,
                    fatG = split.fatG,
                    carbG = split.carbG,
                    tdeeNew = result.tdeeNew,
                    tdeeObserved = result.tdeeObserved,
                    bmr = bmr,
                    trendWeightKg = trendKg,
                    windowStart = window.first,
                    windowEnd = window.second,
                    reasons = reasonsOf(result, plan),
                    warnings = result.warnings + extraWarnings,
                    requiresConfirmation = result.requiresConfirmation || extraWarnings.isNotEmpty(),
                    avgIntakeKcal = result.avgIntakeKcal,
                    trendStartKg = result.trendStartKg,
                    trendEndKg = result.trendEndKg,
                    completeDays = result.completeDays,
                    weighInsInWindow = result.weighInsInWindow,
                    calculatedKcal = roundToTen(result.tdeeNew + result.dailyDeltaKcal),
                    dailyDeltaKcal = result.dailyDeltaKcal,
                    trendSpanDays = result.trendSpanDays,
                    tdeePrevious = result.tdeePrevious,
                    tdeeSmoothed = result.tdeeSmoothed,
                    rateKgPerWeek = plan.rateKgPerWeek,
                    floorKcal = config.displayFloorKcal(sex, bmr),
                    belowFloor = floorOption,
                ),
            )
        }
    }

    private fun roundToTen(kcal: Double): Int = (kcal / ROUND_KCAL).roundToInt() * ROUND_KCAL

    private fun floorApplied(result: TdeeResult.Updated): Boolean =
        result.warnings.any { it is PlanWarning.BelowFloor && it.clamped }

    /**
     * What the same data calls for when the floor is not applied (still bounded by the absolute minimum). Null when it
     * is not lower than the clamped proposal, or when the second run does not produce a result.
     */
    @Suppress("LongParameterList")
    private fun belowFloorOption(
        clamped: TdeeResult.Updated,
        free: TdeeResult,
        plan: SavedPlan,
        trendKg: Double,
        sex: Sex,
        bmr: Double,
    ): BelowFloorOption? {
        val calculated = (free as? TdeeResult.Updated)?.proposedTargetKcal ?: return null
        if (calculated >= clamped.proposedTargetKcal) return null
        val split = MacroSplit.of(calculated, roundToStep(trendKg), plan.macros, config)
        return BelowFloorOption(
            kcal = calculated,
            floorKcal = config.displayFloorKcal(sex, bmr),
            proteinG = split.proteinG,
            fatG = split.fatG,
            carbG = split.carbG,
            atHardMin = (free as? TdeeResult.Updated)?.warnings?.any { it is PlanWarning.BelowHardMinimum } == true,
            warnings = listOfNotNull(split.warning, PlanCalculator.rateWarning(trendKg, plan.rateKgPerWeek, config)),
        )
    }

    private fun reasonsOf(result: TdeeResult.Updated, plan: SavedPlan): List<NormReason> =
        buildList {
            if (result.limitedByWeeklyChange) add(NormReason.WEEKLY_CHANGE_LIMITED)
            if (result.limitedByBmrRange) add(NormReason.BMR_RANGE_LIMITED)
            if (result.bmrBoundOverrodeWeeklyLimit) add(NormReason.BMR_BOUND_OVERRODE_WEEKLY_LIMIT)
            if (result.warnings.any { it is PlanWarning.BelowFloor || it is PlanWarning.BelowHardMinimum }) {
                add(NormReason.CALORIE_FLOOR)
            }
            if (abs(result.proposedTargetKcal - plan.kcalTarget) > config.maxWeeklyChangeKcal) {
                add(NormReason.LARGE_TARGET_CHANGE)
            }
        }
}

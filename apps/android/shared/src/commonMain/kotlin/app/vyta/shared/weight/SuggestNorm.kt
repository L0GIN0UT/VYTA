package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.today
import app.vyta.shared.goals.AdaptiveTdee
import app.vyta.shared.goals.Bmr
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.TdeeResult
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.goals.WeightTrend
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

/** The norm is reviewed at most once a week: after a plan was saved or a proposal was dismissed (spec 3.1, step 6). */
const val NORM_REVIEW_INTERVAL_DAYS = 7

/**
 * The weekly adaptive-TDEE check (docs/product-spec.md 3.1, ADR-0014). It reads the weigh-ins, the diary and the
 * current plan, runs the pure [AdaptiveTdee.recompute] and answers with a [NormSuggestionState]. It writes nothing:
 * the result is a proposal that only [AcceptNormSuggestion] turns into a plan.
 *
 * - Due once [NORM_REVIEW_INTERVAL_DAYS] days passed since the latest of the plan's start and the last dismissal.
 * - The window ends YESTERDAY: today's diary is still being filled in and would pull the average down.
 * - BMR is recomputed from the trend weight at the window end and today's age.
 * - The plan's `tdee` is the previous TDEE; its `kcalTarget`, pace and below-floor confirmation are kept.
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
        if (today < dueOn) return NormSuggestionState.NotDue(dueOn)

        val windowEnd = today.minus(DatePeriod(days = 1))
        val windowStart = windowEnd.minus(DatePeriod(days = config.windowDays - 1))
        val entries = weights.entriesUpTo(windowEnd)
        val weighIns = entries.map { it.toWeighIn() }
        val trendKg =
            WeightTrend.compute(weighIns, config.trendAlpha).lastOrNull()?.trendKg
                ?: return NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(0, config.minWeighIns))

        val bmr = Bmr.mifflinStJeor(profile.sex, profile.ageOn(today), profile.heightCm, trendKg)
        val result =
            AdaptiveTdee.recompute(
                weighIns = weighIns,
                diary = intake.days(windowStart, windowEnd),
                windowEndDay = windowEnd.epochDay(),
                previousTdee = plan.tdee,
                bmr = bmr,
                sex = profile.sex,
                rateKgPerWeek = plan.rateKgPerWeek,
                previousTargetKcal = plan.kcalTarget,
                allowBelowFloor = plan.belowFloorConfirmed,
                config = config,
            )
        return when (result) {
            is TdeeResult.Insufficient -> NormSuggestionState.Insufficient(result.reason)
            is TdeeResult.Invalid -> NormSuggestionState.Invalid
            is TdeeResult.Updated -> proposal(result, plan, today, windowStart to windowEnd, bmr, trendKg)
        }
    }

    @Suppress("LongParameterList")
    private fun proposal(
        result: TdeeResult.Updated,
        plan: SavedPlan,
        today: LocalDate,
        window: Pair<LocalDate, LocalDate>,
        bmr: Double,
        trendKg: Double,
    ): NormSuggestionState =
        if (result.proposedTargetKcal == plan.kcalTarget) {
            NormSuggestionState.Unchanged
        } else {
            NormSuggestionState.Proposal(
                NormSuggestion(
                    basedOnPlanId = plan.id,
                    basedOnPlanUpdatedAt = plan.updatedAt,
                    effectiveFrom = today,
                    previousKcal = plan.kcalTarget,
                    proposedKcal = result.proposedTargetKcal,
                    tdeeNew = result.tdeeNew,
                    tdeeObserved = result.tdeeObserved,
                    bmr = bmr,
                    trendWeightKg = trendKg,
                    windowStart = window.first,
                    windowEnd = window.second,
                    reasons = reasonsOf(result, plan),
                    warnings = result.warnings,
                    requiresConfirmation = result.requiresConfirmation,
                ),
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

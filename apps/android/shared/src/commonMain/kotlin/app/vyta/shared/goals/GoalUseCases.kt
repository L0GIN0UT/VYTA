package app.vyta.shared.goals

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.today
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.datetime.LocalDate

/** `DomainError.Invalid.field` values of [SavePlan]; the UI maps them to messages. */
object PlanField {
    const val TARGET_WEIGHT = "target_weight"

    /** Valid input that the app deliberately does not serve (under 18). */
    const val AGE_MINOR = "age_minor"

    /** The pace exceeds the recommended share of body weight and the user has not acknowledged the warning. */
    const val PACE_UNCONFIRMED = "pace_unconfirmed"

    /** The calculated plan exceeds the sanity caps shared with the server (see [GoalsLimits]); nothing is stored. */
    const val OUT_OF_BOUNDS = "plan_out_of_bounds"
}

/**
 * Calculates the initial plan with [PlanCalculator], validates the target weight and stores the profile and the
 * plan valid from today (replacing a plan saved earlier the same day). Nothing is written on any failure.
 *
 * Target weight: ignored (stored as null) for maintain; for cut it must be below and for gain above the current
 * weight, within the body-weight bounds. It is optional for cut and gain.
 */
class SavePlan(
    private val profiles: ProfileRepository,
    private val clock: AppClock,
    private val ids: IdGenerator,
    private val config: GoalsConfig = GoalsConfig(),
) {
    suspend operator fun invoke(input: PlanInput): DomainResult<SavePlanResult> =
        when (val result = calculate(input)) {
            is PlanResult.Success -> store(input, result.plan)
            is PlanResult.Invalid -> invalid(result.error.name.lowercase())
            is PlanResult.Unsupported -> invalid(PlanField.AGE_MINOR)
        }

    private suspend fun store(input: PlanInput, calculated: Plan): DomainResult<SavePlanResult> {
        val target = if (calculated.goalType == GoalType.MAINTAIN) null else input.targetWeightKg
        val needsAcknowledgement =
            calculated.warnings.any { it is PlanWarning.RateTooAggressive } && !input.acknowledgeAggressivePace
        return when {
            target != null &&
                !isValidTarget(
                    calculated.goalType,
                    input.weightKg,
                    target,
                )
            -> invalid(PlanField.TARGET_WEIGHT)

            needsAcknowledgement -> invalid(PlanField.PACE_UNCONFIRMED)

            else -> persist(input, calculated, target)
        }
    }

    private suspend fun persist(
        input: PlanInput,
        calculated: Plan,
        target: Double?,
    ): DomainResult<SavePlanResult> {
        val now = clock.nowMillis()
        val today = clock.today()
        val effective = calculated.effectiveRateKgPerWeek(config)
        val plan = calculated.toSaved(ids.newId(), today, input, target, effective, now)
        val profile = UserProfile(input.sex, input.ageYears, today, input.heightCm, input.weightKg, input.activity, now)
        if (!plan.toPayload().isWithinBounds() || !profile.toPayload().isWithinBounds()) {
            return invalid(PlanField.OUT_OF_BOUNDS)
        }
        val stored = profiles.save(profile, plan)
        return DomainResult.Success(
            SavePlanResult(
                stored,
                calculated.warnings + unreachableWarning(stored, input.weightKg, today),
            ),
        )
    }

    private fun calculate(input: PlanInput): PlanResult =
        PlanCalculator.initialPlan(
            BodyProfile(input.sex, input.ageYears, input.heightCm, input.weightKg),
            input.activity,
            input.rateKgPerWeek,
            input.macros,
            input.allowBelowFloor,
            config,
        )

    private fun isValidTarget(
        type: GoalType,
        currentKg: Double,
        targetKg: Double,
    ): Boolean {
        val inBounds = targetKg.isInRange(BodyProfile.MIN_WEIGHT_KG, BodyProfile.MAX_WEIGHT_KG)
        val rightSide = if (type == GoalType.CUT) targetKg < currentKg else targetKg > currentKg
        return inBounds && rightSide
    }

    private fun unreachableWarning(
        plan: SavedPlan,
        currentKg: Double,
        today: LocalDate,
    ): List<PlanWarning> =
        if (plan.targetWeightKg == null || plan.expectedGoalDate(currentKg, today) != null) {
            emptyList()
        } else {
            listOf(PlanWarning.TargetUnreachable)
        }

    @Suppress("LongParameterList")
    private fun Plan.toSaved(
        id: String,
        validFrom: LocalDate,
        input: PlanInput,
        target: Double?,
        effectiveRate: Double,
        now: Long,
    ) = SavedPlan(
        id = id,
        validFrom = validFrom,
        goalType = goalType,
        rateKgPerWeek = input.rateKgPerWeek,
        effectiveRateKgPerWeek = effectiveRate,
        macros = input.macros,
        bmr = bmr,
        tdee = tdee,
        kcalTarget = kcalTarget,
        proteinG = proteinG,
        fatG = fatG,
        carbG = carbG,
        belowFloorConfirmed = input.allowBelowFloor,
        targetWeightKg = target,
        createdAt = now,
        updatedAt = now,
    )
}

/** The plan in force today; follows the date, so it switches by itself at midnight. */
class ObserveCurrentPlan(
    private val profiles: ProfileRepository,
    private val clock: AppClock,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<SavedPlan?> = todayFlow(clock).flatMapLatest { profiles.observePlanFor(it) }
}

/** Whether the user has finished onboarding: any plan counts, whatever its date (used for routing). */
class ObserveHasPlan(
    private val profiles: ProfileRepository,
) {
    operator fun invoke(): Flow<Boolean> = profiles.observeHasAnyPlan()
}

/** The plan in force on [date], for showing past diary days against the goal of that time. */
class ObservePlanFor(
    private val profiles: ProfileRepository,
) {
    operator fun invoke(date: LocalDate): Flow<SavedPlan?> = profiles.observePlanFor(date)
}

class ObserveProfile(
    private val profiles: ProfileRepository,
) {
    operator fun invoke(): Flow<UserProfile?> = profiles.observeProfile()
}

/** Age of the stored profile today; null before onboarding. */
class AgeOn(
    private val clock: AppClock,
) {
    operator fun invoke(profile: UserProfile?): Int? = profile?.ageOn(clock.today())
}

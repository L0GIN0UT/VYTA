package app.vyta.shared.goals

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.today
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** `DomainError.Invalid.field` values of [SavePlan]; the UI maps them to messages. */
object PlanField {
    const val TARGET_WEIGHT = "target_weight"

    /** Valid input that the app deliberately does not serve (under 18). */
    const val AGE_MINOR = "age_minor"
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
        if (target != null && !isValidTarget(calculated.goalType, input.weightKg, target)) {
            return invalid(PlanField.TARGET_WEIGHT)
        }
        val now = clock.nowMillis()
        val today = clock.today()
        val plan = calculated.toSaved(ids.newId(), today, input, target, now)
        val profile = UserProfile(input.sex, input.ageYears, today, input.heightCm, input.weightKg, input.activity, now)
        profiles.save(profile, plan)
        return DomainResult.Success(SavePlanResult(plan, calculated.warnings))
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

    private fun Plan.toSaved(
        id: String,
        validFrom: LocalDate,
        input: PlanInput,
        target: Double?,
        now: Long,
    ) = SavedPlan(
        id = id,
        validFrom = validFrom,
        goalType = goalType,
        rateKgPerWeek = input.rateKgPerWeek,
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

/** The plan in force today; re-evaluated each time the flow is collected. */
class ObserveCurrentPlan(
    private val profiles: ProfileRepository,
    private val clock: AppClock,
) {
    operator fun invoke(): Flow<SavedPlan?> = profiles.observePlanFor(clock.today())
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

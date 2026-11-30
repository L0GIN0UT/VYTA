package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.common.today
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.isWithinBounds
import app.vyta.shared.goals.toPayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/** `DomainError.Invalid.field` of [AcceptNormSuggestion] when the proposal no longer matches today's plan. */
const val STALE_SUGGESTION = "stale_suggestion"

/**
 * Turns an accepted [NormSuggestion] into a new goal plan valid from today, through the same
 * [ProfileRepository.save] path that onboarding and plan editing use (one transaction: profile, plan and the two
 * outbox ops).
 *
 * The new plan keeps the goal type, pace, macro settings, target weight and floor confirmation of the plan it was
 * based on; it takes the proposed kcal, the new TDEE and the BMR from the proposal. Protein and fat grams are
 * recomputed from the trend weight, carbohydrates are the calorie remainder (as in `PlanCalculator`). The profile
 * keeps everything but its weight, which becomes the trend weight (the weight "at calculation").
 *
 * Refused as [STALE_SUGGESTION] when the plan changed since the proposal or the proposal is from another day.
 * Never called automatically.
 */
class AcceptNormSuggestion(
    private val profiles: ProfileRepository,
    private val clock: AppClock,
    private val ids: IdGenerator,
    private val config: GoalsConfig = GoalsConfig(),
) {
    @Suppress("ReturnCount")
    suspend operator fun invoke(suggestion: NormSuggestion): DomainResult<SavedPlan> {
        val today = clock.today()
        val profile = profiles.observeProfile().first() ?: return notFound("profile", "self")
        val current = profiles.observePlanFor(today).first() ?: return notFound("goal_plan", today.toString())
        if (suggestion.effectiveFrom != today ||
            current.id != suggestion.basedOnPlanId ||
            current.updatedAt != suggestion.basedOnPlanUpdatedAt
        ) {
            return invalid(STALE_SUGGESTION)
        }
        val now = clock.nowMillis()
        val trendKg = roundToStep(suggestion.trendWeightKg)
        val plan = current.adopt(suggestion, ids.newId(), today, trendKg, now)
        val updatedProfile = profile.copy(weightKg = trendKg, updatedAt = now)
        return if (plan.toPayload().isWithinBounds() && updatedProfile.toPayload().isWithinBounds()) {
            DomainResult.Success(profiles.save(updatedProfile, plan))
        } else {
            invalid(PlanField.OUT_OF_BOUNDS)
        }
    }

    private fun SavedPlan.adopt(
        suggestion: NormSuggestion,
        newId: String,
        validFrom: LocalDate,
        weightKg: Double,
        now: Long,
    ): SavedPlan {
        val protein = macros.proteinGPerKg * weightKg
        val fat = macros.fatGPerKg * weightKg
        val carbKcal =
            suggestion.proposedKcal - protein * config.kcalPerGramProtein - fat * config.kcalPerGramFat
        return copy(
            id = newId,
            validFrom = validFrom,
            effectiveRateKgPerWeek =
                (suggestion.proposedKcal - suggestion.tdeeNew) * config.daysPerWeek / config.kcalPerKg,
            bmr = suggestion.bmr,
            tdee = suggestion.tdeeNew,
            kcalTarget = suggestion.proposedKcal,
            proteinG = protein.roundToInt(),
            fatG = fat.roundToInt(),
            carbG = maxOf(0.0, carbKcal / config.kcalPerGramCarb).roundToInt(),
            createdAt = now,
            updatedAt = now,
        )
    }
}

/** Remembers when the user last declined a proposal, so the next check is a week later. */
interface NormReviewStore {
    suspend fun lastDismissedOn(): LocalDate?

    suspend fun dismiss(on: LocalDate)
}

/** Kept in `app_meta` (local only; wiped with the user's data on sign-out). */
class SqlDelightNormReviewStore(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
) : NormReviewStore {
    override suspend fun lastDismissedOn(): LocalDate? =
        withContext(dispatcher) {
            database.appMetaQueries
                .selectValue(DISMISSED_KEY)
                .executeAsOneOrNull()
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        }

    override suspend fun dismiss(on: LocalDate) {
        withContext(dispatcher) { database.appMetaQueries.upsert(DISMISSED_KEY, on.toString()) }
    }

    companion object {
        /** `app_meta` key of the day a norm proposal was last declined. */
        const val DISMISSED_KEY = "norm_suggestion_dismissed_on"
    }
}

/** "Keep the current norm": no plan change, the next proposal is considered a week from today. */
class DismissNormSuggestion(
    private val reviews: NormReviewStore,
    private val clock: AppClock,
) {
    suspend operator fun invoke() = reviews.dismiss(clock.today())
}

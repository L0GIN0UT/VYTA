package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.common.today
import app.vyta.shared.db.NORM_DISMISSED_KEY
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.isWithinBounds
import app.vyta.shared.goals.toPayload
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** `DomainError.Invalid.field` of [AcceptNormSuggestion] when the proposal no longer matches today's plan. */
const val STALE_SUGGESTION = "stale_suggestion"

/**
 * Turns an accepted [NormSuggestion] into a new goal plan valid from today, through the same
 * [ProfileRepository] that onboarding and plan editing use (one transaction: profile, plan and the two outbox ops).
 *
 * The new plan keeps the goal type, pace, macro settings and target weight of the plan it was based on; it takes the
 * proposed kcal, the macro grams the user was shown, the new TDEE and the BMR from the proposal. It does NOT inherit
 * `belowFloorConfirmed`: the proposal was computed without it, so the floor applies unless the user explicitly
 * chooses otherwise for this proposal (UI note: "keep below the floor" is a per-proposal decision). The profile keeps
 * everything but its weight, which becomes the trend weight (the weight "at calculation").
 *
 * Refused as [STALE_SUGGESTION] when the plan changed since the proposal or the proposal is from another day; the
 * check and the write are one transaction ([ProfileRepository.saveIfCurrent]), so an edit made in between cannot be
 * overwritten. Never called automatically.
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
        if (suggestion.effectiveFrom != today) return invalid(STALE_SUGGESTION)
        val now = clock.nowMillis()
        val trendKg = roundToStep(suggestion.trendWeightKg)
        val plan = current.adopt(suggestion, ids.newId(), today, now)
        val updatedProfile = profile.copy(weightKg = trendKg, updatedAt = now)
        if (!plan.toPayload().isWithinBounds() || !updatedProfile.toPayload().isWithinBounds()) {
            return invalid(PlanField.OUT_OF_BOUNDS)
        }
        val saved =
            profiles.saveIfCurrent(
                updatedProfile,
                plan,
                suggestion.basedOnPlanId,
                suggestion.basedOnPlanUpdatedAt,
                suggestion.basedOnProfileUpdatedAt,
            )
        return if (saved == null) invalid(STALE_SUGGESTION) else DomainResult.Success(saved)
    }

    private fun SavedPlan.adopt(
        suggestion: NormSuggestion,
        newId: String,
        validFrom: LocalDate,
        now: Long,
    ): SavedPlan =
        copy(
            id = newId,
            validFrom = validFrom,
            effectiveRateKgPerWeek =
                (suggestion.proposedKcal - suggestion.tdeeNew) * config.daysPerWeek / config.kcalPerKg,
            bmr = suggestion.bmr,
            tdee = suggestion.tdeeNew,
            kcalTarget = suggestion.proposedKcal,
            proteinG = suggestion.proteinG,
            fatG = suggestion.fatG,
            carbG = suggestion.carbG,
            belowFloorConfirmed = false,
            createdAt = now,
            updatedAt = now,
        )
}

/** Remembers when the user last declined a proposal, so the next check is a week later. */
interface NormReviewStore {
    suspend fun lastDismissedOn(): LocalDate?

    suspend fun dismiss(on: LocalDate)
}

/** Kept in `app_meta` under [NORM_DISMISSED_KEY] (local only; wiped with the user's data on sign-out). */
class SqlDelightNormReviewStore(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
    private val logger: SyncLogger,
) : NormReviewStore {
    override suspend fun lastDismissedOn(): LocalDate? =
        withContext(dispatcher) {
            database.appMetaQueries
                .selectValue(NORM_DISMISSED_KEY)
                .executeAsOneOrNull()
                ?.let(::parse)
        }

    override suspend fun dismiss(on: LocalDate) {
        withContext(dispatcher) { database.appMetaQueries.upsert(NORM_DISMISSED_KEY, on.toString()) }
    }

    /** An unreadable value is logged by class name only and treated as "never dismissed". */
    private fun parse(value: String): LocalDate? =
        try {
            LocalDate.parse(value)
        } catch (e: IllegalArgumentException) {
            logger.warn("norm review: unreadable dismissal date: ${e::class.simpleName}")
            null
        }
}

/** "Keep the current norm": no plan change, the next proposal is considered a week from today. */
class DismissNormSuggestion(
    private val reviews: NormReviewStore,
    private val clock: AppClock,
) {
    suspend operator fun invoke() = reviews.dismiss(clock.today())
}

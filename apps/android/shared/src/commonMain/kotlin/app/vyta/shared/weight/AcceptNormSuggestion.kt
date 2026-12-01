package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound
import app.vyta.shared.common.today
import app.vyta.shared.db.NORM_DISMISSED_KEY
import app.vyta.shared.db.NORM_REOPENED_KEY
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.goals.isWithinBounds
import app.vyta.shared.goals.toPayload
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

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
    /** The plain accept: the proposed (floor-respecting) norm, or the calculated one when [allowBelowFloor]. */
    suspend operator fun invoke(suggestion: NormSuggestion, allowBelowFloor: Boolean = false): DomainResult<SavedPlan> =
        when (val result = acceptUndoable(suggestion, allowBelowFloor)) {
            is DomainResult.Success -> DomainResult.Success(result.value.plan)
            is DomainResult.Failure -> result
        }

    /**
     * Accepts and hands back what [UndoAcceptNorm] needs to take it back. With [allowBelowFloor] the saved norm is
     * [NormSuggestion.belowFloor] (kcal and macros exactly as shown on the confirmation) and the plan gets
     * `belowFloorConfirmed = true`; without such an option the call is refused as out of bounds.
     */
    @Suppress("ReturnCount")
    suspend fun acceptUndoable(suggestion: NormSuggestion, allowBelowFloor: Boolean): DomainResult<AcceptedNorm> {
        val today = clock.today()
        val profile = profiles.observeProfile().first() ?: return notFound("profile", "self")
        val current = profiles.observePlanFor(today).first() ?: return notFound("goal_plan", today.toString())
        if (suggestion.effectiveFrom != today) return invalid(STALE_SUGGESTION)
        val chosen = if (allowBelowFloor) suggestion.belowFloor ?: return invalid(PlanField.OUT_OF_BOUNDS) else null
        val now = clock.nowMillis()
        val trendKg = roundToStep(suggestion.trendWeightKg)
        val plan = current.adopt(suggestion, chosen, ids.newId(), today, now)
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
            ) ?: return invalid(STALE_SUGGESTION)
        return DomainResult.Success(AcceptedNorm(saved.plan, saved.profileUpdatedAt, current, profile))
    }

    private fun SavedPlan.adopt(
        suggestion: NormSuggestion,
        belowFloor: BelowFloorOption?,
        newId: String,
        validFrom: LocalDate,
        now: Long,
    ): SavedPlan {
        val kcal = belowFloor?.kcal ?: suggestion.proposedKcal
        return copy(
            id = newId,
            validFrom = validFrom,
            effectiveRateKgPerWeek = (kcal - suggestion.tdeeNew) * config.daysPerWeek / config.kcalPerKg,
            bmr = suggestion.bmr,
            tdee = suggestion.tdeeNew,
            kcalTarget = kcal,
            proteinG = belowFloor?.proteinG ?: suggestion.proteinG,
            fatG = belowFloor?.fatG ?: suggestion.fatG,
            carbG = belowFloor?.carbG ?: suggestion.carbG,
            belowFloorConfirmed = belowFloor != null,
            createdAt = now,
            updatedAt = now,
        )
    }
}

/**
 * What an accepted norm replaced: the stored new [plan], the `updatedAt` of the profile after the write, and the plan
 * and profile that were in force before. Held by the caller for the few seconds the undo action is offered.
 */
data class AcceptedNorm(
    val plan: SavedPlan,
    val profileUpdatedAt: Long,
    val previousPlan: SavedPlan,
    val previousProfile: UserProfile,
)

/**
 * Takes an accepted norm back (owner decision 4): the previous plan values and the previous profile weight are saved
 * again valid from today (a plan of the same day is updated in place, so the history never holds two plans for one
 * date), and the proposal becomes available again. Refused as [STALE_SUGGESTION] if the plan or the profile changed
 * after the accept (the check and the write share one transaction), so a later edit is never overwritten.
 */
class UndoAcceptNorm(
    private val profiles: ProfileRepository,
    private val reviews: NormReviewStore,
    private val clock: AppClock,
) {
    suspend operator fun invoke(accepted: AcceptedNorm): DomainResult<SavedPlan> {
        val now = clock.nowMillis()
        val plan =
            accepted.previousPlan.copy(
                validFrom = accepted.plan.validFrom,
                createdAt = accepted.plan.createdAt,
                updatedAt = now,
            )
        val profile = accepted.previousProfile.copy(updatedAt = now)
        val restored =
            profiles.saveIfCurrent(profile, plan, accepted.plan.id, accepted.plan.updatedAt, accepted.profileUpdatedAt)
        return if (restored == null) {
            invalid(STALE_SUGGESTION)
        } else {
            reviews.reopen(restored.plan.id, restored.plan.updatedAt)
            DomainResult.Success(restored.plan)
        }
    }
}

/** Remembers when the user last declined a proposal, so the next check is a week later. */
interface NormReviewStore {
    suspend fun lastDismissedOn(): LocalDate?

    /** Remembers the day of the dismissal and forgets any reopening. */
    suspend fun dismiss(on: LocalDate)

    /** After an undone accept: the review of the plan row ([planId], [updatedAt]) is due at once. */
    suspend fun reopen(planId: String, updatedAt: Long)

    /** True while that exact plan row (same id and `updatedAt`) is the one that was reopened. */
    suspend fun isReopenedFor(planId: String, updatedAt: Long): Boolean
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
        withContext(dispatcher) {
            database.transaction {
                database.appMetaQueries.upsert(NORM_DISMISSED_KEY, on.toString())
                database.appMetaQueries.deleteKey(NORM_REOPENED_KEY)
            }
        }
    }

    override suspend fun reopen(planId: String, updatedAt: Long) {
        withContext(dispatcher) { database.appMetaQueries.upsert(NORM_REOPENED_KEY, "$planId:$updatedAt") }
    }

    override suspend fun isReopenedFor(planId: String, updatedAt: Long): Boolean =
        withContext(dispatcher) {
            database.appMetaQueries.selectValue(NORM_REOPENED_KEY).executeAsOneOrNull() == "$planId:$updatedAt"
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
    /** Returns the day the next check is due: the one rule for "a week from today". */
    suspend operator fun invoke(): LocalDate {
        val today = clock.today()
        reviews.dismiss(today)
        return today.plus(DatePeriod(days = NORM_REVIEW_INTERVAL_DAYS))
    }
}

package app.vyta.shared.goals

import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.db.SyncStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Whether the signed-in user has a plan, as far as routing can tell. The plan is synced, so an empty local table is
 * ambiguous right after sign-in on a new phone: it may only mean "not pulled yet".
 */
sealed interface PlanPresence {
    /** A plan exists locally (of any date, so a device clock set back cannot send the user to onboarding). */
    data object HasPlan : PlanPresence

    /** No plan and the server history was read completely: the user really is new. */
    data object NoPlan : PlanPresence

    /** No plan yet and the first full pull has not finished: the server may still hold one. */
    data object AwaitingInitialPull : PlanPresence
}

/**
 * Local plan wins; without one the answer depends on the initial pull ([SyncStateStore.INITIAL_PULL_COMPLETE]) of
 * the account that owns the local data. Without an owner nothing is being synced, so waiting would never end.
 */
class ObservePlanPresence(
    private val profiles: ProfileRepository,
    private val syncState: SyncStateStore,
    private val guard: LocalDataGuard,
) {
    operator fun invoke(): Flow<PlanPresence> =
        combine(
            profiles.observeHasAnyPlan(),
            syncState.observe(SyncStateStore.INITIAL_PULL_COMPLETE),
        ) { hasPlan, pullComplete -> hasPlan to (pullComplete != null) }
            .map { (hasPlan, pullComplete) ->
                when {
                    hasPlan -> PlanPresence.HasPlan
                    pullComplete || guard.ownerUserId() == null -> PlanPresence.NoPlan
                    else -> PlanPresence.AwaitingInitialPull
                }
            }.distinctUntilChanged()
}

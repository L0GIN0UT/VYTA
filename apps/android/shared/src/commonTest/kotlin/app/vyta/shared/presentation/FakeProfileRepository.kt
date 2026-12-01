package app.vyta.shared.presentation

import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedGoal
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/** Plan storage reduced to what the presentation tests need: one plan valid from the epoch, or none. */
class FakeProfileRepository : ProfileRepository {
    val plan = MutableStateFlow<SavedPlan?>(null)

    override fun observeProfile(): Flow<UserProfile?> = MutableStateFlow(null)

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan.map { it }

    override fun observeHasAnyPlan(): Flow<Boolean> = plan.map { it != null }

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override fun observePlans(): Flow<List<SavedPlan>> = plan.map { listOfNotNull(it) }

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
        this.plan.value = plan
        return plan
    }

    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal? {
        val current = this.plan.value
        return if (current?.id == basedOnPlanId &&
            current.updatedAt == basedOnPlanUpdatedAt
        ) {
            SavedGoal(save(profile, plan), profile.updatedAt)
        } else {
            null
        }
    }
}

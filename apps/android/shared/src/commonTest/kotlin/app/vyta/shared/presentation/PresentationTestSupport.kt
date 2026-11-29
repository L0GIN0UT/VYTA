package app.vyta.shared.presentation

import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate

/** Plan storage reduced to what the presentation tests need: one plan valid from the epoch, or none. */
class FakeProfileRepository : ProfileRepository {
    val plan = MutableStateFlow<SavedPlan?>(null)

    override fun observeProfile(): Flow<UserProfile?> = MutableStateFlow(null)

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan.map { it }

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override suspend fun save(profile: UserProfile, plan: SavedPlan) {
        this.plan.value = plan
    }
}

fun aPlan() =
    SavedPlan(
        id = "plan-1",
        validFrom = LocalDate(2026, 3, 10),
        goalType = GoalType.MAINTAIN,
        rateKgPerWeek = 0.0,
        macros = MacroSettings(),
        bmr = 1700.0,
        tdee = 2600.0,
        kcalTarget = 2600,
        proteinG = 144,
        fatG = 64,
        carbG = 400,
        belowFloorConfirmed = false,
        targetWeightKg = null,
        createdAt = 1L,
        updatedAt = 1L,
    )

/** ViewModels launch on `Dispatchers.Main`; tests run them eagerly on the test thread. */
@OptIn(ExperimentalCoroutinesApi::class)
fun installTestMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

@OptIn(ExperimentalCoroutinesApi::class)
fun removeTestMain() = Dispatchers.resetMain()

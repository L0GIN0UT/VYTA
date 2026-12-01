package app.vyta.shared.presentation.goal

import app.cash.turbine.test
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SavedGoal
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.runVmTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class InMemoryProfiles : ProfileRepository {
    val profile = MutableStateFlow<UserProfile?>(null)
    val plan = MutableStateFlow<SavedPlan?>(null)
    var saves = 0

    override fun observeProfile(): Flow<UserProfile?> = profile

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan

    override fun observeHasAnyPlan(): Flow<Boolean> = plan.map { it != null }

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override fun observePlans(): Flow<List<SavedPlan>> = MutableStateFlow(listOfNotNull(plan.value))

    // These screens never accept a norm suggestion, so the stale check is not exercised here.
    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal? = SavedGoal(save(profile, plan), profile.updatedAt)

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
        saves++
        this.profile.value = profile
        this.plan.value = plan
        return plan
    }
}

private val IDS = IdGenerator { "019ab697-e80a-7aa0-8aa0-5f0000000009" }

/** The brief's example user: male 34, 180 cm, 78.4 kg, moderate, cut 0.5 kg per week to 72 kg. */
internal suspend fun InMemoryProfiles.seedExample(
    clock: ManualClock,
    rate: Double = -0.5,
    target: Double? = 72.0,
) {
    SavePlan(this, clock, IDS)(
        PlanInput(Sex.MALE, 34, 180.0, 78.4, ActivityLevel.MODERATE, rate, targetWeightKg = target),
    )
    saves = 0
}

class EditGoalViewModelTest {
    private val clock = ManualClock()
    private val profiles = InMemoryProfiles()

    private fun vm() = EditGoalViewModel(profiles, SavePlan(profiles, clock, IDS), clock)

    @Test
    fun withoutAPlanThereIsNothingToEdit() =
        runVmTest {
            val vm = vm()
            assertTrue(vm.state.value.missing)
            assertFalse(vm.state.value.canSave)
        }

    @Test
    fun loadsThePlanInForceWithRowsAndNoChange() =
        runVmTest {
            profiles.seedExample(clock)
            val state = vm().state.value
            assertEquals(GoalChoice.CUT, state.goal)
            assertEquals(0.5, state.paceKgPerWeek)
            assertEquals(72.0, state.targetKg)
            assertEquals(2150, state.kcal)
            assertEquals(listOf(false, true, false), state.rows.map { it.current })
            assertFalse(state.changed)
            assertFalse(state.canSave)
            assertEquals(34, state.about?.ageYears)
        }

    @Test
    fun pickingAPaceShowsItsNormAndEnablesSaving() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.PaceSelected(0.75))
            assertEquals(1880, vm.state.value.kcal)
            assertTrue(vm.state.value.canSave)
            vm.onEvent(EditGoalEvent.PaceSelected(0.5))
            assertFalse(vm.state.value.changed)
        }

    @Test
    fun tappingTheSelectedGoalAgainKeepsThePaceAndTheTarget() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.PaceSelected(0.75))
            vm.onEvent(EditGoalEvent.TargetChanged(70.0))

            vm.onEvent(EditGoalEvent.GoalSelected(GoalChoice.CUT))

            assertEquals(0.75, vm.state.value.paceKgPerWeek)
            assertEquals(70.0, vm.state.value.targetKg)
        }

    @Test
    fun aTargetOnTheWrongSideBlocksSaving() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.TargetChanged(80.0))
            assertIs<TargetHint.WrongSide>(vm.state.value.hint)
            assertFalse(vm.state.value.canSave)
            vm.onEvent(EditGoalEvent.TargetChanged(70.0))
            assertIs<TargetHint.Estimate>(vm.state.value.hint)
            assertTrue(vm.state.value.canSave)
        }

    @Test
    fun holdHasNoRowsAndTheExpenditureAsNorm() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.GoalSelected(GoalChoice.MAINTAIN))
            val state = vm.state.value
            assertTrue(state.rows.isEmpty())
            assertEquals(2700, state.kcal)
            assertEquals(GoalNote.Hold(2700), state.note)
            assertNull(state.targetKg)
        }

    @Test
    fun savingWritesANewPlanAndCloses() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.PaceSelected(0.25))
            vm.effects.test {
                vm.onEvent(EditGoalEvent.Save)
                assertEquals(EditGoalEffect.Close, awaitItem())
            }
            val saved = assertNotNull(profiles.plan.value)
            assertEquals(GoalType.CUT, saved.goalType)
            assertEquals(-0.25, saved.rateKgPerWeek)
            assertEquals(2430, saved.kcalTarget)
            assertEquals(72.0, saved.targetWeightKg)
        }

    @Test
    fun savingWithoutChangesWritesNothing() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.Save)
            assertEquals(0, profiles.saves)
        }

    @Test
    fun changingTheGoalResetsPaceAndTarget() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditGoalEvent.GoalSelected(GoalChoice.GAIN))
            val state = vm.state.value
            assertEquals(0.25, state.paceKgPerWeek)
            assertEquals(82.5, state.targetKg)
            assertEquals(2, state.rows.size)
            assertTrue(state.canSave)
        }
}

class EditAboutViewModelTest {
    private val clock = ManualClock()
    private val profiles = InMemoryProfiles()

    private fun vm() = EditAboutViewModel(profiles, SavePlan(profiles, clock, IDS), clock)

    @Test
    fun showsTheStoredBodyDataAndTheCurrentNorm() =
        runVmTest {
            profiles.seedExample(clock)
            val state = vm().state.value
            assertEquals(Sex.MALE, state.sex)
            assertEquals(34, state.ageYears)
            assertEquals(180, state.heightCm)
            assertEquals(78.4, state.weightKg)
            // The weight is the one of the plan in force: its date is the plan's start.
            assertEquals(profiles.plan.value?.validFrom, state.weightRecordedOn)
            assertNotNull(state.weightRecordedOn)
            assertEquals(2150, state.normBefore)
            assertEquals(2150, state.normAfter)
            assertFalse(state.changed)
        }

    @Test
    fun anEditShowsBeforeAndAfter() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditAboutEvent.ActivitySelected(ActivityLevel.HIGH))
            val state = vm.state.value
            assertEquals(2150, state.normBefore)
            assertTrue(state.normAfter!! > 2150)
            assertTrue(state.changed)
        }

    @Test
    fun ageStaysWithinAdultBounds() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditAboutEvent.AgeChanged(5))
            assertEquals(18, vm.state.value.ageYears)
            vm.onEvent(EditAboutEvent.AgeChanged(500))
            assertEquals(100, vm.state.value.ageYears)
        }

    @Test
    fun savingKeepsGoalAndWeightAndClosesTheScreen() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditAboutEvent.HeightChanged(190))
            vm.effects.test {
                vm.onEvent(EditAboutEvent.Save)
                assertEquals(EditAboutEffect.Close, awaitItem())
            }
            val saved = assertNotNull(profiles.plan.value)
            assertEquals(-0.5, saved.rateKgPerWeek)
            assertEquals(72.0, saved.targetWeightKg)
            assertEquals(190.0, profiles.profile.value?.heightCm)
            assertEquals(78.4, profiles.profile.value?.weightKg)
        }

    @Test
    fun unchangedDataDoNotSave() =
        runVmTest {
            profiles.seedExample(clock)
            val vm = vm()
            vm.onEvent(EditAboutEvent.Save)
            assertEquals(0, profiles.saves)
        }
}

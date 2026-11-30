@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation.onboarding

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.presentation.ManualClock
import app.vyta.shared.presentation.runVmTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class StoredProfiles : ProfileRepository {
    val profile = MutableStateFlow<UserProfile?>(null)
    val plan = MutableStateFlow<SavedPlan?>(null)

    override fun observeProfile(): Flow<UserProfile?> = profile

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan

    override fun observeHasAnyPlan(): Flow<Boolean> = plan.map { it != null }

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
        this.profile.value = profile
        this.plan.value = plan
        return plan
    }
}

class OnboardingViewModelTest {
    private val auth = FakeAuthRepository()
    private val profiles = StoredProfiles()
    private val clock = ManualClock()

    private fun vm(
        mode: OnboardingFlowMode = OnboardingFlowMode.FIRST_RUN,
        handle: SavedStateHandle = SavedStateHandle(),
    ) = OnboardingViewModel(
        mode,
        profiles,
        SavePlan(
            profiles,
            clock,
            IdGenerator {
                "019ab697-e80a-7aa0-8aa0-5f0000000009"
            },
        ),
        auth,
        clock,
        handle,
    )

    private val OnboardingViewModel.current get() = state.value

    /** The brief's example: male 34 / 180 cm / 78.4 kg, moderate, cut 0.5 kg per week. */
    private fun OnboardingViewModel.fillBriefExample() {
        onEvent(OnboardingEvent.SexSelected(Sex.MALE))
        onEvent(OnboardingEvent.AgeChanged(34))
        onEvent(OnboardingEvent.HeightChanged(180))
        onEvent(OnboardingEvent.WeightChanged(78.4))
        onEvent(OnboardingEvent.AboutNext)
        onEvent(OnboardingEvent.ActivitySelected(ActivityLevel.MODERATE))
        onEvent(OnboardingEvent.ActivityNext)
        onEvent(OnboardingEvent.GoalSelected(GoalChoice.CUT))
        onEvent(OnboardingEvent.PaceSelected(0.5))
    }

    @Test
    fun sexIsNotPreselectedAndIsRequiredToContinue() =
        runVmTest {
            val vm = vm()
            assertNull(vm.current.sex)
            assertEquals(StepBlock.SEX_REQUIRED, vm.current.aboutBlock)
            vm.onEvent(OnboardingEvent.AboutNext)
            assertEquals(OnboardingStep.ABOUT, vm.current.step)
            vm.onEvent(OnboardingEvent.SexSelected(Sex.FEMALE))
            assertNull(vm.current.aboutBlock)
            vm.onEvent(OnboardingEvent.AboutNext)
            assertEquals(OnboardingStep.ACTIVITY, vm.current.step)
        }

    @Test
    fun numbersAreClampedToTheirRanges() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.AgeChanged(5))
            assertEquals(18, vm.current.ageYears)
            vm.onEvent(OnboardingEvent.AgeChanged(150))
            assertEquals(100, vm.current.ageYears)
            vm.onEvent(OnboardingEvent.HeightChanged(10))
            assertEquals(120, vm.current.heightCm)
            vm.onEvent(OnboardingEvent.WeightChanged(500.0))
            assertEquals(300.0, vm.current.weightKg)
            vm.onEvent(OnboardingEvent.WeightChanged(78.44))
            assertEquals(78.4, vm.current.weightKg)
        }

    @Test
    fun theAgeStepperStopsAt18BecauseTheAppIsForAdults() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.SexSelected(Sex.MALE))
            vm.onEvent(OnboardingEvent.AgeChanged(16))
            assertEquals(18, vm.current.ageYears)
            vm.onEvent(OnboardingEvent.AboutNext)
            assertEquals(OnboardingStep.ACTIVITY, vm.current.step)
            assertNull(profiles.plan.value)
        }

    @Test
    fun theGoalStepOffersPacesWithTheirNormAndDate() =
        runVmTest {
            val vm = vm()
            vm.fillBriefExample()
            val rows = vm.current.paceRows
            assertEquals(listOf(2430, 2150, 1880), rows.map { it.kcal })
            assertTrue(rows.all { it.date != null })
            assertEquals(2150, rows.first { it.kgPerWeek == vm.current.effectivePace }.kcal)
            vm.onEvent(OnboardingEvent.GoalSelected(GoalChoice.MAINTAIN))
            assertTrue(vm.current.paceRows.isEmpty())
            assertEquals(2700, vm.current.maintainKcal)
        }

    @Test
    fun theAdultsOnlyScreenCanReturnToTheStartScreen() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.ToStart)
            assertEquals(listOf("logout"), auth.calls)
        }

    @Test
    fun backWalksTheStepsAndClosesOnlyWhenEditing() =
        runVmTest {
            val vm = vm()
            vm.effects.test {
                vm.fillBriefExample()
                vm.onEvent(OnboardingEvent.Back)
                assertEquals(OnboardingStep.ACTIVITY, vm.current.step)
                vm.onEvent(OnboardingEvent.Back)
                assertEquals(OnboardingStep.ABOUT, vm.current.step)
                vm.onEvent(OnboardingEvent.Back)
                assertEquals(OnboardingStep.ABOUT, vm.current.step)
                expectNoEvents()
            }
        }

    @Test
    fun theBriefExampleGivesTheDocumentedPlan() =
        runVmTest {
            val vm = vm()
            vm.fillBriefExample()
            vm.onEvent(OnboardingEvent.Calculate)
            assertEquals(OnboardingStep.RESULT, vm.current.step)
            val plan = assertNotNull(vm.current.preview)
            assertEquals(2150, plan.kcal)
            assertEquals(Triple(141, 63, 255), Triple(plan.proteinG, plan.fatG, plan.carbG))
            assertEquals(-0.5, plan.kgPerWeek)
            assertEquals(1744.0, plan.bmrKcal)
        }

    @Test
    fun aCutPaceAboveOnePercentOfBodyWeightIsNotOffered() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.WeightChanged(70.0))
            assertEquals(listOf(0.25, 0.5), vm.current.paceOptions.map { it.kgPerWeek })
            vm.onEvent(OnboardingEvent.WeightChanged(78.4))
            assertEquals(listOf(0.25, 0.5, 0.75), vm.current.paceOptions.map { it.kgPerWeek })
            vm.onEvent(OnboardingEvent.PaceSelected(0.75))
            vm.onEvent(OnboardingEvent.WeightChanged(70.0))
            assertEquals(0.5, vm.current.effectivePace)
        }

    @Test
    fun theFastGainNeedsAnAcknowledgement() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.SexSelected(Sex.MALE))
            vm.onEvent(OnboardingEvent.GoalSelected(GoalChoice.GAIN))
            assertEquals(0.25, vm.current.effectivePace)
            assertNull(vm.current.goalBlock)
            vm.onEvent(OnboardingEvent.PaceSelected(0.5))
            assertEquals(StepBlock.PACE_UNCONFIRMED, vm.current.goalBlock)
            vm.onEvent(OnboardingEvent.AboutNext)
            vm.onEvent(OnboardingEvent.ActivityNext)
            vm.onEvent(OnboardingEvent.Calculate)
            assertEquals(OnboardingStep.GOAL, vm.current.step)

            vm.onEvent(OnboardingEvent.PaceAcknowledged(true))
            vm.onEvent(OnboardingEvent.Calculate)
            assertEquals(OnboardingStep.RESULT, vm.current.step)
            vm.onEvent(OnboardingEvent.StartDiary)
            assertEquals(GoalType.GAIN, profiles.plan.value?.goalType)
        }

    @Test
    fun theTargetMustBeOnTheRightSideOfTheCurrentWeight() =
        runVmTest {
            val vm = vm()
            vm.fillBriefExample()
            vm.onEvent(OnboardingEvent.TargetChanged(80.0))
            assertTrue(vm.current.goalHint is GoalHint.WrongSide)
            assertEquals(StepBlock.TARGET_WRONG_SIDE, vm.current.goalBlock)
            vm.onEvent(OnboardingEvent.Calculate)
            assertEquals(OnboardingStep.GOAL, vm.current.step)
            vm.onEvent(OnboardingEvent.TargetChanged(72.0))
            assertNull(vm.current.goalBlock)
        }

    @Test
    fun theGoalDateIsEstimatedFromTheEffectivePaceInWholeWeeks() =
        runVmTest {
            val vm = vm()
            vm.fillBriefExample()
            vm.onEvent(OnboardingEvent.TargetChanged(72.0))
            val hint = vm.current.goalHint as GoalHint.Estimate
            assertEquals(6.4, hint.diffKg)
            // ceil(6.4 / 0.5) = 13 weeks from 2026-11-29.
            assertEquals(LocalDate(2027, 2, 28), hint.date)
            assertFalse(hint.showYear)

            // 18.4 kg at 0.25 kg per week is 74 weeks: far enough that the year is shown.
            vm.onEvent(OnboardingEvent.PaceSelected(0.25))
            vm.onEvent(OnboardingEvent.TargetChanged(60.0))
            assertTrue((vm.current.goalHint as GoalHint.Estimate).showYear)
        }

    @Test
    fun maintainNeedsNoTargetAndNoPace() =
        runVmTest {
            val vm = vm()
            vm.fillBriefExample()
            vm.onEvent(OnboardingEvent.GoalSelected(GoalChoice.MAINTAIN))
            assertNull(vm.current.targetWeightKg)
            assertNull(vm.current.goalHint)
            vm.onEvent(OnboardingEvent.Calculate)
            val plan = assertNotNull(vm.current.preview)
            assertEquals(2700, plan.kcal)
            assertNull(plan.goalDate)
        }

    private fun OnboardingViewModel.fillSmallWoman(activity: ActivityLevel) {
        onEvent(OnboardingEvent.SexSelected(Sex.FEMALE))
        onEvent(OnboardingEvent.AgeChanged(30))
        onEvent(OnboardingEvent.HeightChanged(160))
        onEvent(OnboardingEvent.WeightChanged(52.0))
        onEvent(OnboardingEvent.AboutNext)
        onEvent(OnboardingEvent.ActivitySelected(activity))
        onEvent(OnboardingEvent.ActivityNext)
        onEvent(OnboardingEvent.PaceSelected(0.5))
        onEvent(OnboardingEvent.Calculate)
    }

    @Test
    fun aNormBelowTheFloorAsksWhatToDoAndTheFloorIsTheSafeChoice() =
        runVmTest {
            val vm = vm()
            vm.fillSmallWoman(ActivityLevel.LIGHT)
            val dialog = assertNotNull(vm.current.floorDialog)
            assertFalse(dialog.hard)
            assertEquals(1210, dialog.floorKcal)
            assertEquals(1110, dialog.requestedKcal)
            assertTrue(dialog.floorIsBmr)
            assertEquals(OnboardingStep.GOAL, vm.current.step)

            vm.onEvent(OnboardingEvent.FloorChoose)
            assertNull(vm.current.floorDialog)
            assertEquals(1210, vm.current.preview?.kcal)
        }

    @Test
    fun keepingTheLowerNormIsAllowedAboveTheAbsoluteMinimum() =
        runVmTest {
            val vm = vm()
            vm.fillSmallWoman(ActivityLevel.LIGHT)
            vm.onEvent(OnboardingEvent.FloorKeep)
            assertEquals(1110, vm.current.preview?.kcal)
            vm.onEvent(OnboardingEvent.StartDiary)
            assertEquals(true, profiles.plan.value?.belowFloorConfirmed)
        }

    @Test
    fun belowTheAbsoluteMinimumOnlyTheFloorIsOffered() =
        runVmTest {
            val vm = vm()
            vm.fillSmallWoman(ActivityLevel.SEDENTARY)
            assertTrue(assertNotNull(vm.current.floorDialog).hard)
            vm.onEvent(OnboardingEvent.FloorKeep)
            assertNull(vm.current.preview)
            vm.onEvent(OnboardingEvent.FloorDismiss)
            assertNull(vm.current.floorDialog)
            assertEquals(OnboardingStep.GOAL, vm.current.step)
        }

    @Test
    fun savingTheFirstPlanStoresItAndLeavesNavigationToTheRootGraph() =
        runVmTest {
            val vm = vm()
            vm.effects.test {
                vm.fillBriefExample()
                vm.onEvent(OnboardingEvent.Calculate)
                vm.onEvent(OnboardingEvent.StartDiary)
                assertEquals(2150, profiles.plan.value?.kcalTarget)
                assertEquals(78.4, profiles.profile.value?.weightKg)
                expectNoEvents()
            }
        }

    @Test
    fun editingPrefillsFromTheStoredProfileAndClosesAfterSaving() =
        runVmTest {
            val seed = vm()
            seed.fillBriefExample()
            seed.onEvent(OnboardingEvent.TargetChanged(72.0))
            seed.onEvent(OnboardingEvent.Calculate)
            seed.onEvent(OnboardingEvent.StartDiary)

            val vm = vm(OnboardingFlowMode.EDIT_GOAL)
            assertTrue(vm.current.editing)
            assertEquals(Sex.MALE, vm.current.sex)
            assertEquals(34, vm.current.ageYears)
            assertEquals(180, vm.current.heightCm)
            assertEquals(78.4, vm.current.weightKg)
            assertEquals(ActivityLevel.MODERATE, vm.current.activity)
            assertEquals(GoalChoice.CUT, vm.current.goal)
            assertEquals(0.5, vm.current.paceKgPerWeek)
            assertEquals(72.0, vm.current.targetWeightKg)

            vm.effects.test {
                vm.onEvent(OnboardingEvent.AboutNext)
                vm.onEvent(OnboardingEvent.ActivityNext)
                vm.onEvent(OnboardingEvent.Calculate)
                vm.onEvent(OnboardingEvent.StartDiary)
                assertEquals(OnboardingEffect.Close, awaitItem())
            }
        }

    @Test
    fun backOnTheFirstStepClosesWhenEditing() =
        runVmTest {
            val seed = vm()
            seed.fillBriefExample()
            seed.onEvent(OnboardingEvent.Calculate)
            seed.onEvent(OnboardingEvent.StartDiary)
            val vm = vm(OnboardingFlowMode.EDIT_GOAL)
            vm.effects.test {
                vm.onEvent(OnboardingEvent.Back)
                assertEquals(OnboardingEffect.Close, awaitItem())
            }
        }
}

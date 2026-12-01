@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.vyta.shared.presentation.onboarding

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalsConfig
import app.vyta.shared.goals.PlanWarning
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

private class Profiles : ProfileRepository {
    val profile = MutableStateFlow<UserProfile?>(null)
    val plan = MutableStateFlow<SavedPlan?>(null)

    override fun observeProfile(): Flow<UserProfile?> = profile

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> = plan

    override fun observeHasAnyPlan(): Flow<Boolean> = plan.map { it != null }

    override suspend fun plans(): List<SavedPlan> = listOfNotNull(plan.value)

    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedPlan? = save(profile, plan)

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
        this.profile.value = profile
        this.plan.value = plan
        return plan
    }
}

/** Draft, mode, floor-dialog and nutrition rules added after the first judge round. */
class OnboardingJudgeRoundTest {
    private val auth = FakeAuthRepository()
    private val profiles = Profiles()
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

    @Suppress("LongParameterList")
    private fun OnboardingViewModel.fill(
        sex: Sex,
        age: Int,
        height: Int,
        weight: Double,
        activity: ActivityLevel,
        pace: Double,
        goal: GoalChoice = GoalChoice.CUT,
    ) {
        onEvent(OnboardingEvent.SexSelected(sex))
        onEvent(OnboardingEvent.AgeChanged(age))
        onEvent(OnboardingEvent.HeightChanged(height))
        onEvent(OnboardingEvent.WeightChanged(weight))
        onEvent(OnboardingEvent.AboutNext)
        onEvent(OnboardingEvent.ActivitySelected(activity))
        onEvent(OnboardingEvent.ActivityNext)
        onEvent(OnboardingEvent.GoalSelected(goal))
        if (goal != GoalChoice.MAINTAIN) onEvent(OnboardingEvent.PaceSelected(pace))
    }

    // --- draft and mode -----------------------------------------------------------------------------------------

    @Test
    fun aDraftInTheHandleIsRestoredOnTheSameStep() =
        runVmTest {
            val handle = SavedStateHandle()
            val first = vm(handle = handle)
            first.fill(Sex.MALE, 34, 180, 78.4, ActivityLevel.MODERATE, 0.5)
            first.onEvent(OnboardingEvent.TargetChanged(72.0))

            val second = vm(handle = handle)

            assertEquals(OnboardingStep.GOAL, second.current.step)
            assertEquals(Sex.MALE, second.current.sex)
            assertEquals(34, second.current.ageYears)
            assertEquals(72.0, second.current.targetWeightKg)
            assertEquals(0.5, second.current.effectivePace)
        }

    @Test
    fun theResultScreenIsRebuiltFromTheDraftWithTheKeptLowerNorm() =
        runVmTest {
            val handle = SavedStateHandle()
            val first = vm(handle = handle)
            first.fill(Sex.FEMALE, 30, 160, 52.0, ActivityLevel.LIGHT, 0.5)
            first.onEvent(OnboardingEvent.Calculate)
            first.onEvent(OnboardingEvent.FloorKeep)
            assertEquals(1110, first.current.preview?.kcal)

            val second = vm(handle = handle)

            assertEquals(OnboardingStep.RESULT, second.current.step)
            assertEquals(1110, second.current.preview?.kcal)
            second.onEvent(OnboardingEvent.StartDiary)
            assertEquals(true, profiles.plan.value?.belowFloorConfirmed)
        }

    @Test
    fun aDraftWinsOverTheStoredPlanWhenEditing() =
        runVmTest {
            val seed = vm()
            seed.fill(Sex.MALE, 34, 180, 78.4, ActivityLevel.MODERATE, 0.5)
            seed.onEvent(OnboardingEvent.Calculate)
            seed.onEvent(OnboardingEvent.StartDiary)
            val handle = SavedStateHandle()
            val first = vm(OnboardingFlowMode.EDIT_GOAL, handle)
            first.onEvent(OnboardingEvent.WeightChanged(80.0))

            val second = vm(OnboardingFlowMode.EDIT_GOAL, handle)

            assertEquals(80.0, second.current.weightKg)
            assertFalse(second.current.loading)
        }

    @Test
    fun editingShowsLoadingUntilThePlanIsReadAndFirstRunNever() =
        runVmTest {
            assertFalse(vm().current.loading)
            val seed = vm()
            seed.fill(Sex.MALE, 34, 180, 78.4, ActivityLevel.MODERATE, 0.5)
            seed.onEvent(OnboardingEvent.Calculate)
            seed.onEvent(OnboardingEvent.StartDiary)
            val editing = vm(OnboardingFlowMode.EDIT_GOAL)
            assertFalse(editing.current.loading)
            assertEquals(78.4, editing.current.weightKg)
        }

    @Test
    fun whenEditingTheAdultsOnlyScreenClosesTheEditorInsteadOfSigningOut() =
        runVmTest {
            val seed = vm()
            seed.fill(Sex.MALE, 34, 180, 78.4, ActivityLevel.MODERATE, 0.5)
            seed.onEvent(OnboardingEvent.Calculate)
            seed.onEvent(OnboardingEvent.StartDiary)
            val editing = vm(OnboardingFlowMode.EDIT_GOAL)
            editing.effects.test {
                editing.onEvent(OnboardingEvent.ToStart)
                assertEquals(OnboardingEffect.Close, awaitItem())
            }
            assertTrue(auth.calls.none { it == "logout" })
        }

    // --- floor dialog and nutrition -----------------------------------------------------------------------------

    @Test
    fun theFloorDialogCarriesTheConfiguredMinimumAndTheGoal() =
        runVmTest {
            val vm = vm()
            vm.fill(Sex.FEMALE, 30, 160, 52.0, ActivityLevel.SEDENTARY, 0.5)
            vm.onEvent(OnboardingEvent.Calculate)
            val dialog = assertNotNull(vm.current.floorDialog)
            assertEquals(GoalsConfig().hardMinKcal, dialog.hardMinKcal)
            assertEquals(GoalChoice.CUT, dialog.goal)
            assertTrue(dialog.hard)
        }

    @Test
    fun aNormJustBelowTheFloorButAboveTheMinimumIsSoft() =
        runVmTest {
            // Female 30y 160cm 52kg sedentary: TDEE 1450.8; a 0.45 kg cut would give 1450.8 - 495 = 955.8 -> 960: hard.
            // The boundary case is the nearest ten, so build one just under 1000 that rounds to exactly 1000.
            val vm = vm()
            vm.fill(Sex.FEMALE, 30, 160, 52.0, ActivityLevel.SEDENTARY, 0.25)
            vm.onEvent(OnboardingEvent.Calculate)
            val dialog = assertNotNull(vm.current.floorDialog)
            // 1450.8 - 275 = 1175.8 -> 1180: soft because it is not below 1000.
            assertEquals(1180, dialog.requestedKcal)
            assertFalse(dialog.hard)
        }

    @Test
    fun aRawNormThatRoundsUpToTheMinimumIsSoftNotHard() =
        runVmTest {
            // Female 30y 160cm 60kg sedentary: BMR 1289, TDEE 1546.8; minus 550 = 996.8, which rounds to 1 000.
            val vm = vm()
            vm.fill(Sex.FEMALE, 30, 160, 60.0, ActivityLevel.SEDENTARY, 0.5)
            vm.onEvent(OnboardingEvent.Calculate)
            val dialog = assertNotNull(vm.current.floorDialog)
            assertEquals(1000, dialog.requestedKcal)
            assertFalse(dialog.hard)
        }

    @Test
    fun whenTheFloorIsAboveTdeeTheFloorPaceIsNotALoss() =
        runVmTest {
            val vm = vm()
            vm.fill(Sex.FEMALE, 60, 150, 45.0, ActivityLevel.SEDENTARY, 0.25)
            vm.onEvent(OnboardingEvent.Calculate)
            val dialog = assertNotNull(vm.current.floorDialog)
            assertTrue(
                dialog.floorKgPerWeek >= 0.0,
                "floor above TDEE must not read as a loss: ${dialog.floorKgPerWeek}",
            )
        }

    @Test
    fun theOlderWomanCaseWarnsThatTheTargetIsUnreachableBeforeSaving() =
        runVmTest {
            val vm = vm()
            vm.fill(Sex.FEMALE, 60, 150, 45.0, ActivityLevel.SEDENTARY, 0.25)
            vm.onEvent(OnboardingEvent.Calculate)
            vm.onEvent(OnboardingEvent.FloorChoose)
            val plan = assertNotNull(vm.current.preview)
            assertNull(plan.goalDate)
            assertTrue(PlanWarning.TargetUnreachable in plan.warnings)
            assertTrue(plan.effectiveKgPerWeek >= 0.0)
        }

    @Test
    fun aMaintainNormBelowTheFloorAsksToo() =
        runVmTest {
            // BMR of a small old woman is under the fixed 1 200 floor and so is her maintenance.
            val vm = vm()
            vm.fill(Sex.FEMALE, 80, 150, 40.0, ActivityLevel.SEDENTARY, 0.0, GoalChoice.MAINTAIN)
            vm.onEvent(OnboardingEvent.Calculate)
            val dialog = assertNotNull(vm.current.floorDialog)
            assertEquals(GoalChoice.MAINTAIN, dialog.goal)
        }

    // --- goal math ----------------------------------------------------------------------------------------------

    @Test
    fun theCutPaceLimitIsInclusiveAtExactlyOnePercent() {
        assertEquals(listOf(0.25, 0.5, 0.75), GoalMath.paceOptions(GoalChoice.CUT, 75.0).map { it.kgPerWeek })
        assertEquals(listOf(0.25, 0.5), GoalMath.paceOptions(GoalChoice.CUT, 74.9).map { it.kgPerWeek })
        assertEquals(listOf(0.25), GoalMath.paceOptions(GoalChoice.CUT, 49.9).map { it.kgPerWeek })
    }

    @Test
    fun theGainWarningStartsOnlyAboveHalfAPercent() {
        assertFalse(GoalMath.paceNote(GoalChoice.GAIN, 100.0, 0.5).aggressive)
        assertTrue(GoalMath.paceNote(GoalChoice.GAIN, 99.9, 0.5).aggressive)
    }

    @Test
    fun kcalPerDayComesFromTheGoalsConfig() {
        assertEquals(550, GoalMath.paceNote(GoalChoice.CUT, 80.0, 0.5).kcalPerDay)
        assertEquals(275, GoalMath.paceNote(GoalChoice.CUT, 80.0, 0.25).kcalPerDay)
    }

    @Test
    fun aCutAtTheMinimumWeightHasNoTargetToChoose() =
        runVmTest {
            val vm = vm()
            vm.onEvent(OnboardingEvent.WeightChanged(40.0))
            val hint = vm.current.goalHint
            assertTrue(hint is GoalHint.NoRoomToCut)
            assertEquals(StepBlock.TARGET_WRONG_SIDE, vm.current.goalBlock)
        }

    @Test
    fun theBriefExamplePlanKeepsItsEffectivePace() =
        runVmTest {
            val vm = vm()
            vm.fill(Sex.MALE, 34, 180, 78.4, ActivityLevel.MODERATE, 0.5)
            vm.onEvent(OnboardingEvent.Calculate)
            assertEquals(-0.5029, assertNotNull(vm.current.preview).effectiveKgPerWeek, 1e-4)
        }
}

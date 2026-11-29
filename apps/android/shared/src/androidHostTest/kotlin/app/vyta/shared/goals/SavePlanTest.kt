package app.vyta.shared.goals

import app.cash.turbine.test
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.TestEnv
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavePlanTest {
    private val env = TestEnv()
    private val today = LocalDate(2026, 3, 10)

    @AfterTest
    fun close() = env.close()

    @Suppress("LongParameterList")
    private fun input(
        rate: Double = -0.5,
        weight: Double = 80.0,
        target: Double? = 75.0,
        allowBelowFloor: Boolean = false,
        height: Double = 180.0,
        age: Int = 30,
    ) = PlanInput(
        sex = Sex.MALE,
        ageYears = age,
        heightCm = height,
        weightKg = weight,
        activity = ActivityLevel.MODERATE,
        rateKgPerWeek = rate,
        allowBelowFloor = allowBelowFloor,
        targetWeightKg = target,
    )

    private fun DomainResult<SavePlanResult>.invalidField(): String {
        val failure = assertIs<DomainResult.Failure>(this)
        return assertIs<DomainError.Invalid>(failure.error).field
    }

    @Test
    fun savesTheCalculatedPlanValidFromTodayAndTheProfile() =
        runTest {
            val saved = env.savePlan(input()).successOrFail()

            val expected =
                assertIs<PlanResult.Success>(
                    PlanCalculator.initialPlan(BodyProfile(Sex.MALE, 30, 180.0, 80.0), ActivityLevel.MODERATE, -0.5),
                ).plan
            assertEquals(expected.kcalTarget, saved.plan.kcalTarget)
            assertEquals(expected.proteinG, saved.plan.proteinG)
            assertEquals(GoalType.CUT, saved.plan.goalType)
            assertEquals(today, saved.plan.validFrom)
            assertEquals(75.0, saved.plan.targetWeightKg)
            assertEquals(saved.plan, env.profiles.observePlanFor(today).first())

            val profile = env.profiles.observeProfile().first()
            assertEquals(80.0, profile?.weightKg)
            assertEquals(today, profile?.ageRecordedOn)
            assertEquals(30, profile?.ageOn(today))
        }

    @Test
    fun warningsOfTheCalculatorAreReturnedWithTheSavedPlan() =
        runTest {
            val result = env.savePlan(input(rate = -1.5, target = 70.0)).successOrFail()

            assertTrue(result.warnings.any { it is PlanWarning.RateTooAggressive })
        }

    @Test
    fun savingAgainTheSameDayReplacesThePlanAndTheProfile() =
        runTest {
            env.savePlan(input(rate = -0.5)).successOrFail()
            val second = env.savePlan(input(rate = -0.25, weight = 79.0)).successOrFail()

            assertEquals(listOf(second.plan), env.profiles.plans())
            assertEquals(
                79.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
        }

    @Test
    fun aNewDayKeepsTheHistoryAndEachDateSeesItsOwnPlan() =
        runTest {
            val first = env.savePlan(input(rate = -0.5)).successOrFail().plan
            env.clock.millis += MILLIS_PER_DAY * 2
            val second = env.savePlan(input(rate = 0.0, target = null)).successOrFail().plan

            assertEquals(2, env.profiles.plans().size)
            assertNull(env.profiles.observePlanFor(LocalDate(2026, 3, 9)).first())
            assertEquals(first, env.profiles.observePlanFor(LocalDate(2026, 3, 10)).first())
            assertEquals(first, env.profiles.observePlanFor(LocalDate(2026, 3, 11)).first())
            assertEquals(second, env.profiles.observePlanFor(LocalDate(2026, 3, 12)).first())
            assertEquals(second, env.profiles.observePlanFor(LocalDate(2030, 1, 1)).first())
        }

    @Test
    fun currentPlanFollowsNewSavesLive() =
        runTest {
            ObserveCurrentPlan(env.profiles, env.clock)().test {
                assertNull(awaitItem())
                val saved = env.savePlan(input()).successOrFail().plan
                assertEquals(saved, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun maintainStoresNoTargetEvenIfOneIsPassed() =
        runTest {
            val saved = env.savePlan(input(rate = 0.0, target = 80.0)).successOrFail()

            assertEquals(GoalType.MAINTAIN, saved.plan.goalType)
            assertNull(saved.plan.targetWeightKg)
        }

    @Test
    fun aCutNeedsATargetBelowTheCurrentWeight() =
        runTest {
            assertEquals("target_weight", env.savePlan(input(rate = -0.5, weight = 80.0, target = 80.0)).invalidField())
            assertEquals("target_weight", env.savePlan(input(rate = -0.5, weight = 80.0, target = 85.0)).invalidField())
            assertTrue(env.profiles.plans().isEmpty())
        }

    @Test
    fun aGainNeedsATargetAboveTheCurrentWeight() =
        runTest {
            assertEquals("target_weight", env.savePlan(input(rate = 0.25, weight = 70.0, target = 70.0)).invalidField())
            assertEquals("target_weight", env.savePlan(input(rate = 0.25, weight = 70.0, target = 65.0)).invalidField())
            assertEquals(
                72.0,
                env
                    .savePlan(input(rate = 0.25, weight = 70.0, target = 72.0))
                    .successOrFail()
                    .plan.targetWeightKg,
            )
        }

    @Test
    fun aTargetOutsideTheWeightBoundsOrNonFiniteIsRejected() =
        runTest {
            assertEquals("target_weight", env.savePlan(input(rate = -0.5, weight = 80.0, target = 20.0)).invalidField())
            assertEquals(
                "target_weight",
                env.savePlan(input(rate = 0.25, weight = 80.0, target = 400.0)).invalidField(),
            )
            assertEquals("target_weight", env.savePlan(input(rate = -0.5, target = Double.NaN)).invalidField())
        }

    @Test
    fun aTargetIsOptionalForCutAndGain() =
        runTest {
            assertNull(
                env
                    .savePlan(input(rate = -0.5, target = null))
                    .successOrFail()
                    .plan.targetWeightKg,
            )
        }

    @Test
    fun invalidBodyInputIsRejectedWithTheOffendingField() =
        runTest {
            assertEquals("height", env.savePlan(input(height = 50.0)).invalidField())
            assertEquals("weight", env.savePlan(input(weight = 10.0, target = null)).invalidField())
            assertEquals("age", env.savePlan(input(age = 130)).invalidField())
            assertEquals("age_minor", env.savePlan(input(age = 17)).invalidField())
            assertEquals("rate", env.savePlan(input(rate = Double.NaN)).invalidField())
            assertTrue(env.profiles.plans().isEmpty())
            assertNull(env.profiles.observeProfile().first())
        }

    @Test
    fun belowFloorConfirmationIsStored() =
        runTest {
            val confirmed = env.savePlan(input(rate = -1.0, allowBelowFloor = true, target = 70.0)).successOrFail()
            assertTrue(confirmed.plan.belowFloorConfirmed)

            env.clock.millis += MILLIS_PER_DAY
            val normal = env.savePlan(input()).successOrFail()
            assertFalse(normal.plan.belowFloorConfirmed)
        }

    @Test
    fun aStoredPlanKeepsTheMacroSettings() =
        runTest {
            val request = input().copy(macros = MacroSettings(proteinGPerKg = 2.0, fatGPerKg = 1.0))

            val plan = env.savePlan(request).successOrFail().plan

            assertEquals(MacroSettings(2.0, 1.0), plan.macros)
            assertEquals(160, plan.proteinG)
        }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
    }
}

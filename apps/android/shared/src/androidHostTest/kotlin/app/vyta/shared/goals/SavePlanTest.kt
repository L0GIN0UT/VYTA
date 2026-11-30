package app.vyta.shared.goals

import app.cash.turbine.test
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.TestEnv
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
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
        sex: Sex = Sex.MALE,
        activity: ActivityLevel = ActivityLevel.MODERATE,
        acknowledgePace: Boolean = false,
    ) = PlanInput(
        sex = sex,
        ageYears = age,
        heightCm = height,
        weightKg = weight,
        activity = activity,
        rateKgPerWeek = rate,
        allowBelowFloor = allowBelowFloor,
        targetWeightKg = target,
        acknowledgeAggressivePace = acknowledgePace,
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
            val result = env.savePlan(input(rate = -1.5, target = 70.0, acknowledgePace = true)).successOrFail()

            assertTrue(result.warnings.any { it is PlanWarning.RateTooAggressive })
        }

    @Test
    fun savingAgainTheSameDayReplacesThePlanAndTheProfile() =
        runTest {
            val first = env.savePlan(input(rate = -0.5)).successOrFail()
            env.clock.millis += 60_000L
            val second = env.savePlan(input(rate = -0.25, weight = 79.0)).successOrFail()

            assertEquals(listOf(second.plan), env.profiles.plans())
            assertEquals(first.plan.id, second.plan.id, "the same-day row is updated, not recreated")
            assertEquals(first.plan.createdAt, second.plan.createdAt)
            assertEquals(
                79.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
        }

    @Test
    fun aSameDaySaveWithTheClockMovedBackKeepsTheRowConsistent() =
        runTest {
            val first = env.savePlan(input()).successOrFail()
            env.clock.millis -= 60_000L

            val second = env.savePlan(input(rate = -0.25)).successOrFail()

            assertEquals(first.plan.id, second.plan.id)
            assertEquals(first.plan.createdAt, second.plan.createdAt)
            assertTrue(second.plan.updatedAt >= second.plan.createdAt)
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
            val confirmed =
                env
                    .savePlan(
                        input(rate = -1.0, allowBelowFloor = true, target = 70.0, acknowledgePace = true),
                    ).successOrFail()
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

    @Test
    fun theEffectivePaceOfAClampedTargetIsStoredAndNoDateIsPromisedBeyondIt() =
        runTest {
            // 52 kg, sedentary, -0.75 kg/week: the 1210 kcal floor wins and the real pace is about -0.22 kg/week.
            val saved =
                env
                    .savePlan(
                        input(
                            rate = -0.75,
                            weight = 52.0,
                            target = 50.0,
                            height = 160.0,
                            sex = Sex.FEMALE,
                            activity = ActivityLevel.SEDENTARY,
                            acknowledgePace = true,
                        ),
                    ).successOrFail()

            assertEquals(1210, saved.plan.kcalTarget)
            assertEquals(-0.22, saved.plan.effectiveRateKgPerWeek, 0.01)
            assertEquals(-0.75, saved.plan.rateKgPerWeek)
            assertEquals(
                today.plus(DatePeriod(days = 7 * 10)),
                saved.plan.expectedGoalDate(52.0, today),
                "2 kg at 0.22 kg/week is 10 whole weeks, not the 3 weeks the requested pace would give",
            )
            assertFalse(saved.warnings.contains(PlanWarning.TargetUnreachable))
        }

    @Test
    fun aCutThatTheFloorTurnsIntoNoDeficitHasNoDateAndAWarning() =
        runTest {
            val saved =
                env
                    .savePlan(
                        input(
                            rate = -0.25,
                            weight = 35.0,
                            target = 33.0,
                            height = 120.0,
                            age = 90,
                            sex = Sex.FEMALE,
                            activity = ActivityLevel.SEDENTARY,
                        ),
                    ).successOrFail()

            assertTrue(saved.plan.effectiveRateKgPerWeek > 0.0)
            assertNull(saved.plan.expectedGoalDate(35.0, today))
            assertTrue(saved.warnings.contains(PlanWarning.TargetUnreachable))
        }

    @Test
    fun anAggressivePaceNeedsExplicitAcknowledgement() =
        runTest {
            // 80 kg: 1 % per week is 0.8 kg, so -1.0 is too aggressive; +0.5 kg/week is 0.62 %, above the 0.5 % limit.
            assertEquals("pace_unconfirmed", env.savePlan(input(rate = -1.0, target = 70.0)).invalidField())
            assertEquals("pace_unconfirmed", env.savePlan(input(rate = 0.5, target = 85.0)).invalidField())
            assertTrue(env.profiles.plans().isEmpty())

            env.savePlan(input(rate = -1.0, target = 70.0, acknowledgePace = true)).successOrFail()
        }

    @Test
    fun aRateBeyondTheHardBoundsIsInvalidEvenWhenAcknowledged() =
        runTest {
            assertEquals("rate", env.savePlan(input(rate = -1.6, target = 70.0, acknowledgePace = true)).invalidField())
            assertEquals("rate", env.savePlan(input(rate = 1.1, target = 90.0, acknowledgePace = true)).invalidField())
        }

    @Test
    fun anyPlanCountsForRoutingEvenWhenItsDateIsInTheFuture() =
        runTest {
            env.savePlan(input()).successOrFail()
            env.clock.millis -= MILLIS_PER_DAY * 3 // the device clock jumps back

            assertTrue(ObserveHasPlan(env.profiles)().first())
            assertNull(ObserveCurrentPlan(env.profiles, env.clock)().first(), "no plan is valid on the earlier day")
        }

    @Test
    fun aPlanBeyondTheSyncCapsIsRefusedBeforeAnythingIsWritten() =
        runTest {
            var saves = 0
            val counting =
                object : ProfileRepository by env.profiles {
                    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan {
                        saves++
                        return env.profiles.save(profile, plan)
                    }
                }
            // A calorie floor far above any real one pushes the target beyond the 13500 kcal cap.
            val config = GoalsConfig(floorKcalMale = 20_000.0)

            val result = SavePlan(counting, env.clock, env.ids, config)(input(rate = -0.5, target = null))

            assertEquals(PlanField.OUT_OF_BOUNDS, result.invalidField())
            assertEquals(0, saves)
            assertTrue(env.outbox().isEmpty())
            assertTrue(env.profiles.plans().isEmpty())
        }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
    }
}

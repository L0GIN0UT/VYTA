@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.Sex
import app.vyta.shared.sync.RecordingSyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MS_PER_DAY = 86_400_000L

/**
 * Below-the-floor proposals (owner decision 3) and the undo of an accepted norm (decision 4). The scenario is the
 * one of the floor test in [SuggestNormTest]: female, 30 y, 160 cm, 61 kg, sedentary, cut 0.2 kg/week, intake
 * 1100 kcal. BMR 1299, TDEE 1558.8; the proposal is clamped to the floor 1300, the calculated target is 1208.9.
 */
class NormFloorAndUndoTest : WeightDbTest() {
    private val windowStart = LocalDate(2026, 2, 24)
    private val windowDays = (0 until 14).map { windowStart.plus(DatePeriod(days = it)) }
    private val warmUpDays = (1..10).map { windowStart.plus(DatePeriod(days = -it)) }
    private val logger = RecordingSyncLogger()
    private val reviews by lazy { SqlDelightNormReviewStore(env.database, Dispatchers.Unconfined, logger) }
    private val intake by lazy { SqlDelightIntakeHistory(env.database, Dispatchers.Unconfined, logger) }
    private val suggest by lazy { SuggestNorm(env.profiles, weights, intake, reviews, env.clock) }
    private val accept by lazy { AcceptNormSuggestion(env.profiles, env.clock, env.ids) }
    private val undo by lazy { UndoAcceptNorm(env.profiles, reviews, env.clock) }

    private suspend fun floorScenario(
        rate: Double = -0.2,
        kcal: Double = 1100.0,
        belowFloorPlan: Boolean = false,
    ) {
        env.clock.millis -= 14 * MS_PER_DAY
        env
            .savePlan(
                PlanInput(
                    Sex.FEMALE,
                    30,
                    160.0,
                    61.0,
                    ActivityLevel.SEDENTARY,
                    rate,
                    allowBelowFloor = belowFloorPlan,
                    acknowledgeAggressivePace = true,
                ),
            ).successOrFail()
        env.clock.millis += 14 * MS_PER_DAY
        val f = food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id
        warmUpDays.forEach { logWeight(it, 61.0) }
        windowDays.forEach {
            logWeight(it, 61.0)
            add(f, kcal, it)
            env.diary.setCompleted(it, true)
        }
    }

    /**
     * Male, 40 y, 180 cm, 120 kg, sedentary, cut 1.2 kg/week, 1000 kcal a day: the free target is far below the floor
     */
    private suspend fun heavyScenario() {
        env.clock.millis -= 14 * MS_PER_DAY
        env
            .savePlan(
                PlanInput(
                    Sex.MALE,
                    40,
                    180.0,
                    120.0,
                    ActivityLevel.SEDENTARY,
                    -1.2,
                    acknowledgeAggressivePace = true,
                ),
            ).successOrFail()
        env.clock.millis += 14 * MS_PER_DAY
        val f = food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id
        warmUpDays.forEach { logWeight(it, 120.0) }
        windowDays.forEach {
            logWeight(it, 120.0)
            add(f, 1000.0, it)
            env.diary.setCompleted(it, true)
        }
    }

    private suspend fun proposal() = assertIs<NormSuggestionState.Proposal>(suggest()).suggestion

    private suspend fun plan() = assertNotNull(env.profiles.observePlanFor(TODAY).first())

    private fun field(result: DomainResult<*>) =
        assertIs<DomainError.Invalid>(assertIs<DomainResult.Failure>(result).error).field

    @Test
    fun aClampedProposalExposesTheCalculatedValueBelowTheFloorWithConsistentMacros() =
        runTest {
            floorScenario()

            val s = proposal()
            val option = assertNotNull(s.belowFloor)

            assertEquals(1300, s.proposedKcal)
            assertEquals(1210, option.kcal) // 1208.9 to the nearest 10
            assertEquals(option.kcal, s.calculatedKcal, "the calculated target is the below-floor option")
            assertEquals(s.tdeeNew + s.dailyDeltaKcal, 1208.9, 1e-6)
            assertFalse(option.atHardMin)
            assertEquals(1300, option.floorKcal)
            // protein 109.8 -> 110, fat 48.8 -> 49, carbs (1210 - 439.2 - 439.2) / 4 = 82.9 -> 83
            assertEquals(Triple(110, 49, 83), Triple(option.proteinG, option.fatG, option.carbG))
        }

    @Test
    fun aBelowFloorOptionThatLeavesNoRoomForCarbsCarriesTheWarning() =
        runTest {
            heavyScenario()

            val option = assertNotNull(proposal().belowFloor)

            // Protein 216 g and fat 96 g alone (1728 kcal) exceed the calculated norm: carbs are 0, and it is said.
            assertEquals(0, option.carbG)
            assertTrue(option.warnings.any { it is PlanWarning.CarbsNegative }, option.warnings.toString())
        }

    @Test
    fun aNormalBelowFloorOptionCarriesNoCarbWarning() =
        runTest {
            floorScenario()

            assertTrue(assertNotNull(proposal().belowFloor).warnings.none { it is PlanWarning.CarbsNegative })
        }

    @Test
    fun aPlanAlreadyOnTheFloorStillGetsAProposalCarryingTheLowerOption() =
        runTest {
            heavyScenario()

            val s = proposal()

            // The proposal equals the current norm (the floor), yet the data calls for less: not "unchanged".
            assertEquals(s.previousKcal, s.proposedKcal)
            assertNotNull(s.belowFloor)
        }

    @Test
    fun noBelowFloorOptionWhenTheFloorDidNotApply() =
        runTest {
            floorScenario(rate = 0.0, kcal = 1500.0)

            assertNull((suggest() as? NormSuggestionState.Proposal)?.suggestion?.belowFloor)
        }

    @Test
    fun theHardMinimumStillBoundsTheCalculatedValue() =
        runTest {
            // A fast cut wants far below 1000 kcal: the option is the 1000 kcal absolute minimum, never lower.
            floorScenario(rate = -0.9, belowFloorPlan = true)

            val option = assertNotNull(proposal().belowFloor)

            assertEquals(1000, option.kcal)
            assertTrue(option.atHardMin)
            assertTrue(proposal().calculatedKcal < 1000, "the unbounded calculation is still reported")
        }

    @Test
    fun acceptingBelowTheFloorSavesTheCalculatedValueConfirmedWithItsOwnMacros() =
        runTest {
            floorScenario()
            val s = proposal()

            val saved = accept(s, allowBelowFloor = true).successOrFail()

            assertEquals(1210, saved.kcalTarget)
            assertTrue(saved.belowFloorConfirmed)
            assertEquals(Triple(110, 49, 83), Triple(saved.proteinG, saved.fatG, saved.carbG))
            assertEquals((1210 - s.tdeeNew) * 7.0 / 7700.0, saved.effectiveRateKgPerWeek, 1e-9)
            assertEquals(saved, plan())
        }

    @Test
    fun acceptingNormallyStillTakesTheFloorAndDoesNotConfirmBelowFloor() =
        runTest {
            floorScenario()

            val saved = accept(proposal()).successOrFail()

            assertEquals(1300, saved.kcalTarget)
            assertFalse(saved.belowFloorConfirmed)
        }

    @Test
    fun belowFloorWithoutAnOptionIsRefused() =
        runTest {
            floorScenario()
            val withoutOption = proposal().copy(belowFloor = null)

            assertEquals(PlanField.OUT_OF_BOUNDS, field(accept(withoutOption, allowBelowFloor = true)))
        }

    @Test
    fun undoRestoresThePreviousNormProfileWeightAndBringsTheProposalBack() =
        runTest {
            floorScenario()
            val before = plan()
            val profileBefore = assertNotNull(env.profiles.observeProfile().first())
            val s = proposal()
            val accepted = accept.acceptUndoable(s, allowBelowFloor = false).successOrFail()
            assertEquals(1300, plan().kcalTarget)
            assertIs<NormSuggestionState.NotDue>(suggest())

            undo(accepted).successOrFail()

            val restored = plan()
            assertEquals(TODAY, restored.validFrom)
            assertEquals(
                listOf(before.kcalTarget, before.tdee, before.proteinG, before.fatG, before.carbG, false),
                listOf(
                    restored.kcalTarget,
                    restored.tdee,
                    restored.proteinG,
                    restored.fatG,
                    restored.carbG,
                    restored.belowFloorConfirmed,
                ),
            )
            assertEquals(before.effectiveRateKgPerWeek, restored.effectiveRateKgPerWeek, 1e-12)
            assertEquals(before.bmr, restored.bmr, 1e-12)
            assertEquals(before.rateKgPerWeek, restored.rateKgPerWeek, 1e-12)
            assertEquals(profileBefore.weightKg, assertNotNull(env.profiles.observeProfile().first()).weightKg)
            // The proposal is available again and equal to the one that was undone.
            assertEquals(s.proposedKcal, proposal().proposedKcal)
        }

    @Test
    fun anUndoneProposalCanBeAcceptedAgainAndThenIsNotDueAgain() =
        runTest {
            floorScenario()
            undo(accept.acceptUndoable(proposal(), false).successOrFail()).successOrFail()

            accept(proposal()).successOrFail()

            assertEquals(1300, plan().kcalTarget)
            assertIs<NormSuggestionState.NotDue>(suggest())
        }

    @Test
    fun theUndoTokenCarriesTheProfileUpdatedAtOfTheSameWrite() =
        runTest {
            floorScenario()

            val accepted = accept.acceptUndoable(proposal(), false).successOrFail()

            assertEquals(assertNotNull(env.profiles.observeProfile().first()).updatedAt, accepted.profileUpdatedAt)
        }

    @Test
    fun keepingReturnsTheNextDueDateFromTheSameRuleThatHidesTheCard() =
        runTest {
            floorScenario()

            val due = DismissNormSuggestion(reviews, env.clock)()

            assertEquals(TODAY.plus(DatePeriod(days = 7)), due)
            assertEquals(NormSuggestionState.NotDue(due), suggest())
        }

    @Test
    fun keepingAfterUndoHidesTheProposalForAWeek() =
        runTest {
            floorScenario()
            undo(accept.acceptUndoable(proposal(), false).successOrFail()).successOrFail()

            DismissNormSuggestion(reviews, env.clock)()

            assertEquals(NormSuggestionState.NotDue(TODAY.plus(DatePeriod(days = 7))), suggest())
        }

    @Test
    fun undoIsRefusedWhenThePlanChangedAfterAccepting() =
        runTest {
            floorScenario()
            val accepted = accept.acceptUndoable(proposal(), false).successOrFail()
            env.clock.millis += 60_000
            val edited = plan().copy(kcalTarget = 1500, updatedAt = env.clock.millis)
            env.profiles.save(assertNotNull(env.profiles.observeProfile().first()), edited)

            assertEquals(STALE_SUGGESTION, field(undo(accepted)))
            assertEquals(1500, plan().kcalTarget)
        }

    @Test
    fun undoQueuesTheProfileAndPlanOpsLikeAnyPlanSave() =
        runTest {
            floorScenario()
            val accepted = accept.acceptUndoable(proposal(), false).successOrFail()
            val opsBefore = env.outbox().size

            undo(accepted).successOrFail()

            assertEquals(2, env.outbox().size - opsBefore)
        }
}

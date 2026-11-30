@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MS_PER_DAY = 86_400_000L

/**
 * Reference scenario, checkable by hand. Male, 30 y, 180 cm, 80 kg, moderate, maintain:
 * BMR = 10*80 + 6.25*180 - 5*30 + 5 = 1780; TDEE = 1780 * 1.55 = 2759; target = 2760 (nearest 10).
 * The plan starts on 2026-02-24, today is 2026-03-10, so the window is 2026-02-24..2026-03-09 (14 days).
 */
class SuggestNormTest : WeightDbTest() {
    private val windowStart = LocalDate(2026, 2, 24)
    private val windowDays = (0 until 14).map { windowStart.plus(DatePeriod(days = it)) }
    private val reviews by lazy { SqlDelightNormReviewStore(env.database, Dispatchers.Unconfined) }
    private val intake by lazy { SqlDelightIntakeHistory(env.database, Dispatchers.Unconfined) }
    private val suggest by lazy { SuggestNorm(env.profiles, weights, intake, reviews, env.clock) }

    /** Saves the maintain plan 14 days ago, then moves the clock to today. */
    private suspend fun planFromTwoWeeksAgo(): SavedPlan {
        env.clock.millis -= 14 * MS_PER_DAY
        val plan =
            env.savePlan(PlanInput(Sex.MALE, 30, 180.0, 80.0, ActivityLevel.MODERATE, 0.0)).successOrFail().plan
        env.clock.millis += 14 * MS_PER_DAY
        return plan
    }

    private suspend fun logKcal(date: LocalDate, kcal: Double) {
        // 100 kcal per 100 g: grams equal kcal.
        add(hundredKcalFood(), kcal, date)
    }

    private var foodId: String? = null

    private suspend fun hundredKcalFood(): String =
        foodId ?: food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id.also { foodId = it }

    private suspend fun steadyWeightAndIntake(kcal: Double, weight: Double = 80.0) {
        windowDays.forEach {
            logWeight(it, weight)
            logKcal(it, kcal)
        }
    }

    private suspend fun proposal(): NormSuggestion = assertIs<NormSuggestionState.Proposal>(suggest()).suggestion

    @Test
    fun withoutAProfileOrPlanThereIsNothingToSuggest() = runTest { assertEquals(NormSuggestionState.NoPlan, suggest()) }

    @Test
    fun aPlanSavedLessThanAWeekAgoIsNotDueYet() =
        runTest {
            env.savePlan(PlanInput(Sex.MALE, 30, 180.0, 80.0, ActivityLevel.MODERATE, 0.0)).successOrFail()

            assertEquals(NormSuggestionState.NotDue(LocalDate(2026, 3, 17)), suggest())
        }

    @Test
    fun theReferenceScenarioProposesTheTdeeStepLimitedByTheWeeklyChange() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)

            val s = proposal()

            // TDEE_obs = 2000 - 0 (flat trend); smoothed = 0.7*2759 + 0.3*2000 = 2531.3;
            // clamped to 2759 - 150 = 2609 -> target = round10(2609) = 2610.
            assertEquals(2000.0, s.tdeeObserved, 1e-6)
            assertEquals(2609.0, s.tdeeNew, 1e-6)
            assertEquals(2760, s.previousKcal)
            assertEquals(2610, s.proposedKcal)
            assertEquals(1780.0, s.bmr, 1e-9)
            assertEquals(80.0, s.trendWeightKg, 1e-9)
            assertEquals(LocalDate(2026, 3, 10), s.effectiveFrom)
            assertEquals(windowStart to LocalDate(2026, 3, 9), s.windowStart to s.windowEnd)
            assertEquals(listOf(NormReason.WEEKLY_CHANGE_LIMITED), s.reasons)
            assertEquals(false, s.requiresConfirmation)
        }

    @Test
    fun todaysPartialDiaryDoesNotEnterTheWindow() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            logKcal(LocalDate(2026, 3, 10), 4500.0)
            logWeight(LocalDate(2026, 3, 10), 120.0)

            val s = proposal()

            assertEquals(2000.0, s.tdeeObserved, 1e-6)
            assertEquals(80.0, s.trendWeightKg, 1e-9)
        }

    @Test
    fun aFallingTrendRaisesTheObservedTdeeAboveTheIntake() =
        runTest {
            planFromTwoWeeksAgo()
            // 14 daily weigh-ins falling 0.1 kg a day: trend_end - trend_start is negative.
            windowDays.forEachIndexed { i, d ->
                logWeight(d, 80.0 - 0.1 * i)
                logKcal(d, 2300.0)
            }

            val s = proposal()

            assertTrue(s.tdeeObserved > 2300.0)
            assertTrue(s.trendWeightKg < 80.0)
        }

    @Test
    fun anAverageThatMatchesTheTargetAsksForNothing() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2759.0)

            assertEquals(NormSuggestionState.Unchanged, suggest())
        }

    @Test
    fun withoutWeighInsTheNormStaysAndTheReasonIsTooFewWeighIns() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logKcal(it, 2000.0) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(0, 4)),
                suggest(),
            )
        }

    @Test
    fun threeWeighInsAreNotEnough() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logKcal(it, 2000.0) }
            listOf(0, 6, 13).forEach { logWeight(windowDays[it], 80.0) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(3, 4)),
                suggest(),
            )
        }

    @Test
    fun closedDaysCountTowardsCompleteDaysAndShortDaysDoNot() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logWeight(it, 80.0) }
            // 8 full days and 6 short days (500 kcal): only 8 are complete.
            windowDays.forEachIndexed { i, d -> logKcal(d, if (i < 8) 2000.0 else 500.0) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewCompleteDays(8, 10)),
                suggest(),
            )

            // The user closes two of the short days: now 10 days are complete.
            env.diary.setCompleted(windowDays[8], true)
            env.diary.setCompleted(windowDays[9], true)

            assertIs<NormSuggestionState.Proposal>(suggest())
        }

    @Test
    fun aClosedDayWithNothingLoggedIsNotCounted() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logWeight(it, 80.0) }
            windowDays.take(9).forEach { logKcal(it, 2000.0) }
            windowDays.drop(9).forEach { env.diary.setCompleted(it, true) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewCompleteDays(9, 10)),
                suggest(),
            )
        }

    @Test
    fun decliningDefersTheNextProposalByAWeek() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            assertIs<NormSuggestionState.Proposal>(suggest())

            DismissNormSuggestion(reviews, env.clock)()

            assertEquals(NormSuggestionState.NotDue(LocalDate(2026, 3, 17)), suggest())
            env.clock.millis += 7 * MS_PER_DAY
            // Due again; the window has moved on and holds only 7 of the logged days, so the data is too thin.
            assertIs<NormSuggestionState.Insufficient>(suggest())
        }

    @Test
    fun acceptingSavesANewPlanFromTodayThroughTheProfileRepository() =
        runTest {
            val old = planFromTwoWeeksAgo()
            env.guard.onLogin("user-1")
            steadyWeightAndIntake(2000.0)
            val s = proposal()
            val opsBefore = env.outbox().size

            val saved = AcceptNormSuggestion(env.profiles, env.clock, env.ids)(s).successOrFail()

            assertEquals(LocalDate(2026, 3, 10), saved.validFrom)
            assertTrue(saved.id != old.id)
            assertEquals(2610, saved.kcalTarget)
            assertEquals(2609.0, saved.tdee, 1e-6)
            assertEquals(1780.0, saved.bmr, 1e-9)
            // protein 1.8 * 80 = 144 g, fat 0.8 * 80 = 64 g, carbs = (2610 - 576 - 576) / 4 = 364.5 -> 365 g
            assertEquals(Triple(144, 64, 365), Triple(saved.proteinG, saved.fatG, saved.carbG))
            assertEquals(old.goalType, saved.goalType)
            assertEquals(old.rateKgPerWeek, saved.rateKgPerWeek)
            assertEquals(old.macros, saved.macros)
            assertEquals(saved, env.profiles.observePlanFor(LocalDate(2026, 3, 10)).first())
            assertEquals(old, env.profiles.observePlanFor(LocalDate(2026, 3, 9)).first())
            assertEquals(
                80.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
            // the same two outbox ops as any plan save: the profile, then the plan keyed by its start date
            val newOps = env.outbox().drop(opsBefore)
            assertEquals(listOf("profile", "goal_plan"), newOps.map { it.entity })
            assertEquals("2026-03-10", newOps[1].entity_id)
            val sent = VytaJson.decodeFromString(GoalPlanPayload.serializer(), newOps[1].payload)
            assertEquals(2610, sent.kcalTarget)
        }

    @Test
    fun afterAcceptingTheNextCheckIsAWeekAway() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            AcceptNormSuggestion(env.profiles, env.clock, env.ids)(proposal()).successOrFail()

            assertEquals(NormSuggestionState.NotDue(LocalDate(2026, 3, 17)), suggest())
        }

    @Test
    fun aProposalIsStaleWhenThePlanChangedOrItIsFromAnotherDay() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            val s = proposal()
            val accept = AcceptNormSuggestion(env.profiles, env.clock, env.ids)

            fun stale(result: DomainResult<SavedPlan>) =
                assertIs<DomainError.Invalid>(assertIs<DomainResult.Failure>(result).error).field

            assertEquals(STALE_SUGGESTION, stale(accept(s.copy(basedOnPlanId = "other"))))
            assertEquals(STALE_SUGGESTION, stale(accept(s.copy(basedOnPlanUpdatedAt = s.basedOnPlanUpdatedAt + 1))))
            assertEquals(STALE_SUGGESTION, stale(accept(s.copy(effectiveFrom = LocalDate(2026, 3, 9)))))
            assertEquals(
                2760,
                env.profiles
                    .observePlanFor(LocalDate(2026, 3, 10))
                    .first()
                    ?.kcalTarget,
            )
        }
}

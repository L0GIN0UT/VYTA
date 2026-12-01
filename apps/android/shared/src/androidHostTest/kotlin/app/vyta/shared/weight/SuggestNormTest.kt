@file:Suppress("MagicNumber", "LargeClass")

package app.vyta.shared.weight

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.PlanField
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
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
import kotlin.test.assertTrue

private const val MS_PER_DAY = 86_400_000L

/**
 * Reference scenario, checkable by hand. Male, 30 y, 180 cm, 80 kg, moderate, maintain:
 * BMR = 10*80 + 6.25*180 - 5*30 + 5 = 1780; TDEE = 1780 * 1.55 = 2759; target = 2760 (nearest 10).
 * The plan starts on 2026-02-24, today is 2026-03-10, so the window is 2026-02-24..2026-03-09 (14 days). The EMA
 * needs warm-up: weigh-ins start on 2026-02-14, 10 days before the window.
 */
class SuggestNormTest : WeightDbTest() {
    private val windowStart = LocalDate(2026, 2, 24)
    private val windowDays = (0 until 14).map { windowStart.plus(DatePeriod(days = it)) }
    private val warmUpDays = (1..10).map { windowStart.plus(DatePeriod(days = -it)) }.reversed()
    private val logger = RecordingSyncLogger()
    private val reviews by lazy { SqlDelightNormReviewStore(env.database, Dispatchers.Unconfined, logger) }
    private val intake by lazy { SqlDelightIntakeHistory(env.database, Dispatchers.Unconfined, logger) }
    private val suggest by lazy { SuggestNorm(env.profiles, weights, intake, reviews, env.clock) }
    private val accept by lazy { AcceptNormSuggestion(env.profiles, env.clock, env.ids) }
    private var foodId: String? = null

    /** Saves the maintain plan 14 days ago, then moves the clock to today. */
    private suspend fun planFromTwoWeeksAgo(): SavedPlan {
        env.clock.millis -= 14 * MS_PER_DAY
        val plan =
            env.savePlan(PlanInput(Sex.MALE, 30, 180.0, 80.0, ActivityLevel.MODERATE, 0.0)).successOrFail().plan
        env.clock.millis += 14 * MS_PER_DAY
        return plan
    }

    /** A plan with hand-picked numbers (a stale TDEE, odd macros, a fast pace) saved 14 days ago. */
    @Suppress("LongParameterList")
    private suspend fun customPlan(
        goal: GoalType = GoalType.MAINTAIN,
        rate: Double = 0.0,
        tdee: Double = 1700.0,
        target: Int = 1700,
        macros: MacroSettings = MacroSettings(),
        belowFloor: Boolean = false,
        sex: Sex = Sex.MALE,
    ): SavedPlan {
        val at = env.clock.millis - 14 * MS_PER_DAY
        val plan =
            SavedPlan(
                id = env.ids.newId(),
                validFrom = windowStart,
                goalType = goal,
                rateKgPerWeek = rate,
                effectiveRateKgPerWeek = rate,
                macros = macros,
                bmr = 1780.0,
                tdee = tdee,
                kcalTarget = target,
                proteinG = 144,
                fatG = 64,
                carbG = 100,
                belowFloorConfirmed = belowFloor,
                targetWeightKg = null,
                createdAt = at,
                updatedAt = at,
            )
        env.profiles.save(UserProfile(sex, 30, windowStart, 180.0, 80.0, ActivityLevel.MODERATE, at), plan)
        return plan
    }

    private suspend fun logKcal(date: LocalDate, kcal: Double) {
        // 100 kcal per 100 g: grams equal kcal.
        add(hundredKcalFood(), kcal, date)
    }

    private suspend fun hundredKcalFood(): String =
        foodId ?: food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id.also { foodId = it }

    private suspend fun warmUp(weight: Double = 80.0) = warmUpDays.forEach { logWeight(it, weight) }

    /** Warm-up weigh-ins, then every window day at [weight] and [kcal]. */
    private suspend fun steadyWeightAndIntake(kcal: Double, weight: Double = 80.0) {
        warmUp(weight)
        windowDays.forEach {
            logWeight(it, weight)
            logKcal(it, kcal)
        }
    }

    private suspend fun proposal(): NormSuggestion = assertIs<NormSuggestionState.Proposal>(suggest()).suggestion

    private fun field(result: DomainResult<SavedPlan>) =
        assertIs<DomainError.Invalid>(assertIs<DomainResult.Failure>(result).error).field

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
            assertEquals(emptyList(), s.warnings)
            assertEquals(false, s.requiresConfirmation)
            // protein 1.8 * 80 = 144 g, fat 0.8 * 80 = 64 g, carbs = (2610 - 576 - 576) / 4 = 364.5 -> 365 g
            assertEquals(Triple(144, 64, 365), Triple(s.proteinG, s.fatG, s.carbG))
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
    fun aFallingTrendRaisesTheObservedTdeeByTheExactEmaDifference() =
        runTest {
            planFromTwoWeeksAgo()
            warmUp(80.0)
            // Window weigh-ins fall 0.1 kg a day: 80.0, 79.9, ..., 78.7 (i = 0..13), intake 2300 every day.
            windowDays.forEachIndexed { i, d ->
                logWeight(d, 80.0 - 0.1 * i)
                logKcal(d, 2300.0)
            }

            val s = proposal()

            // EMA, alpha 0.1, daily: t0 = 80, t(i) = t(i-1) + 0.1 * (w(i) - t(i-1)) -> trend_start = 80.0 (the weight
            // of day 0 equals the trend), trend_end = 79.37123207545038 after 13 more steps.
            // TDEE_obs = 2300 - (79.37123207545038 - 80) * 7700 / 13 = 2672.4240783870832
            // TDEE_new = 0.7 * 2759 + 0.3 * 2672.4240783870832 = 2733.0272235161246 (inside 2759 +- 150)
            assertEquals(79.37123207545038, s.trendWeightKg, 1e-9)
            assertEquals(2672.4240783870832, s.tdeeObserved, 1e-6)
            assertEquals(2733.0272235161246, s.tdeeNew, 1e-6)
            assertEquals(2730, s.proposedKcal)
            assertEquals(emptyList(), s.reasons)
        }

    @Test
    fun theObservedExpenditureReconcilesWithTheNumbersTheUserIsShown() =
        runTest {
            planFromTwoWeeksAgo()
            warmUp(80.0)
            windowDays.forEachIndexed { i, d ->
                logWeight(d, 80.0 - 0.1 * i)
                logKcal(d, 2300.0)
            }

            val s = proposal()

            // 14 window days, but the first and last weigh-in are 13 days apart: that span is what is divided by.
            assertEquals(13, s.trendSpanDays)
            assertEquals(14, s.completeDays)
            assertEquals(
                s.tdeeObserved,
                s.avgIntakeKcal - (s.trendEndKg - s.trendStartKg) * 7700.0 / s.trendSpanDays,
                1e-9,
            )
            // What "Подробнее" lists: the expenditure before, the smoothed one, the pace of the plan.
            assertEquals(2759.0, s.tdeePrevious, 1e-9)
            assertEquals(0.7 * 2759.0 + 0.3 * s.tdeeObserved, s.tdeeSmoothed, 1e-9)
            assertEquals(0.0, s.rateKgPerWeek, 1e-9)
        }

    @Test
    fun sparseWeighInsGetTheGapAwareEma() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logKcal(it, 2000.0) }
            // One run: 02-10, 02-17, 02-24, 02-28, 03-03, 03-09 (gaps of 7, 7, 4, 3 and 6 days, none above 7).
            listOf(
                LocalDate(2026, 2, 10) to 80.0,
                LocalDate(2026, 2, 17) to 79.5,
                LocalDate(2026, 2, 24) to 79.0,
                LocalDate(2026, 2, 28) to 78.5,
                LocalDate(2026, 3, 3) to 78.0,
                LocalDate(2026, 3, 9) to 77.5,
            ).forEach { (d, kg) -> logWeight(d, kg) }

            val s = proposal()

            // alpha_eff = 1 - 0.9^gap: t(02-10) = 80; t(02-17) = 80 + (1-0.9^7)*(79.5-80) = 79.73914845;
            // t(02-24) = 79.3535324122748; t(02-28) = 79.06000261569349; t(03-03) = 78.77274190684055;
            // t(03-09) = 78.17638723171325.
            // TDEE_obs = 2000 - (78.17638723171325 - 79.3535324122748) * 7700 / 13 = 2697.232145409535
            assertEquals(78.17638723171325, s.trendWeightKg, 1e-9)
            assertEquals(2697.232145409535, s.tdeeObserved, 1e-6)
            assertEquals(0.7 * 2759.0 + 0.3 * 2697.232145409535, s.tdeeNew, 1e-6)
        }

    @Test
    fun aTrendThatHasNotWarmedUpIsNotUsed() =
        runTest {
            planFromTwoWeeksAgo()
            windowDays.forEach { logKcal(it, 2000.0) }
            // The first weigh-in is only 6 days before the window; the EMA would still lean on its first value.
            repeat(6) { logWeight(LocalDate(2026, 2, 18).plus(DatePeriod(days = it)), 80.0) }
            windowDays.forEach { logWeight(it, 80.0) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TrendWarmingUp(6, 10)),
                suggest(),
            )
        }

    @Test
    fun aLoneOldWeighInBeforeALongSilenceDoesNotWarmTheTrendUp() =
        runTest {
            planFromTwoWeeksAgo()
            // One weigh-in 30 days before the window, then nothing until the daily weighing starts in the window.
            logWeight(LocalDate(2026, 1, 25), 80.0)
            windowDays.forEach {
                logWeight(it, 80.0)
                logKcal(it, 2000.0)
            }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TrendWarmingUp(0, 10)),
                suggest(),
            )
        }

    @Test
    fun exactlyTenWarmUpDaysAreEnough() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)

            assertIs<NormSuggestionState.Proposal>(suggest())
        }

    @Test
    fun weighInsBunchedInUnderAWeekAreTooShortASpan() =
        runTest {
            planFromTwoWeeksAgo()
            warmUp()
            windowDays.forEach { logKcal(it, 2000.0) }
            // Four weigh-ins on four consecutive days: enough in number, spanning only 3 days.
            windowDays.take(4).forEach { logWeight(it, 80.0) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.WeighInSpanTooShort(3, 7)),
                suggest(),
            )
        }

    @Test
    fun anAverageThatMatchesTheTargetAsksForNothing() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2759.0)

            assertIs<NormSuggestionState.Unchanged>(suggest())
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
    fun aDeletedWeighInDoesNotCountTowardsTheTrendOrTheMinimum() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            // 11 of the 14 window weigh-ins are deleted: only 3 stay.
            windowDays.drop(3).forEach { deleteWeight(it) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(3, 4)),
                suggest(),
            )
        }

    @Test
    fun closedDaysCountTowardsCompleteDaysAndShortDaysDoNot() =
        runTest {
            planFromTwoWeeksAgo()
            warmUp()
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
            warmUp()
            windowDays.forEach { logWeight(it, 80.0) }
            windowDays.take(9).forEach { logKcal(it, 2000.0) }
            windowDays.drop(9).forEach { env.diary.setCompleted(it, true) }

            assertEquals(
                NormSuggestionState.Insufficient(InsufficientReason.TooFewCompleteDays(9, 10)),
                suggest(),
            )
        }

    @Test
    fun aDayAboveFifteenThousandKcalIsDroppedNotCountedAsComplete() =
        runTest {
            planFromTwoWeeksAgo()
            warmUp()
            windowDays.forEach { logWeight(it, 80.0) }
            windowDays.take(9).forEach { logKcal(it, 2000.0) }
            // A typo day: four entries of 4000 kcal = 16000 kcal, marked complete, must not become the 10th day.
            repeat(4) { logKcal(windowDays[9], 4000.0) }
            env.diary.setCompleted(windowDays[9], true)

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
    fun anUnreadableDismissalDateIsLoggedAndTreatedAsNeverDismissed() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            env.database.appMetaQueries.upsert(app.vyta.shared.db.NORM_DISMISSED_KEY, "not-a-date")

            assertIs<NormSuggestionState.Proposal>(suggest())
            assertEquals(listOf("norm review: unreadable dismissal date: DateTimeFormatException"), logger.messages)
        }

    @Test
    fun theFloorReasonCarriesTheBelowFloorWarningAndNeedsConfirmation() =
        runTest {
            // Female, 30 y, 160 cm, 61 kg, sedentary: BMR = 610 + 1000 - 150 - 161 = 1299; TDEE = 1299 * 1.2 = 1558.8;
            // cut 0.2 kg/week -> delta -220 -> 1338.8 -> target 1340.
            env.clock.millis -= 14 * MS_PER_DAY
            env.savePlan(PlanInput(Sex.FEMALE, 30, 160.0, 61.0, ActivityLevel.SEDENTARY, -0.2)).successOrFail()
            env.clock.millis += 14 * MS_PER_DAY
            warmUp(61.0)
            windowDays.forEach {
                logWeight(it, 61.0)
                logKcal(it, 1100.0)
                env.diary.setCompleted(it, true) // 1100 kcal is below the 1200 "full day" mark
            }

            val s = proposal()

            // obs = 1100; smoothed = 0.7 * 1558.8 + 0.3 * 1100 = 1421.16; weekly limit 1408.8; BMR floor
            // 1.1 * 1299 = 1428.9 wins -> TDEE 1428.9; raw target 1428.9 - 220 = 1208.9 < floor 1299 -> 1300.
            assertEquals(1428.9, s.tdeeNew, 1e-6)
            assertEquals(1300, s.proposedKcal)
            assertTrue(s.warnings.any { it is PlanWarning.BelowFloor && it.clamped && it.requestedKcal == 1209 })
            assertTrue(NormReason.CALORIE_FLOOR in s.reasons)
            assertTrue(NormReason.BMR_RANGE_LIMITED in s.reasons)
            assertTrue(s.requiresConfirmation)
            // protein 1.8 * 61 = 109.8 -> 110, fat 0.8 * 61 = 48.8 -> 49, carbs (1300 - 439.2 - 439.2) / 4 = 105.4
            assertEquals(Triple(110, 49, 105), Triple(s.proteinG, s.fatG, s.carbG))
        }

    @Test
    fun theBmrBoundBeatingTheWeeklyLimitIsFlaggedAndMovesTheTargetALot() =
        runTest {
            // A stale previous TDEE of 1700 under BMR 1780: the safety range wins over the +-150 step.
            customPlan(tdee = 1700.0, target = 1700)
            steadyWeightAndIntake(2000.0)

            val s = proposal()

            // smoothed = 0.7 * 1700 + 0.3 * 2000 = 1790 (inside 1700 +- 150); BMR range min 1.1 * 1780 = 1958.
            assertEquals(1958.0, s.tdeeNew, 1e-6)
            assertEquals(1960, s.proposedKcal)
            assertTrue(NormReason.BMR_RANGE_LIMITED in s.reasons)
            assertTrue(NormReason.BMR_BOUND_OVERRODE_WEEKLY_LIMIT in s.reasons)
            assertTrue(NormReason.LARGE_TARGET_CHANGE in s.reasons)
            assertFalse(NormReason.WEEKLY_CHANGE_LIMITED in s.reasons)
            assertTrue(s.requiresConfirmation)
        }

    @Test
    fun proteinAndFatAboveTheTargetAreSurfacedNotClamped() =
        runTest {
            // 2.4 g/kg protein and 4 g/kg fat at 80 kg: 192 g (768 kcal) + 320 g (2880 kcal) vs a 1960 kcal target.
            customPlan(tdee = 1700.0, target = 1700, macros = MacroSettings(2.4, 4.0))
            steadyWeightAndIntake(2000.0)

            val s = proposal()

            assertEquals(Triple(192, 320, 0), Triple(s.proteinG, s.fatG, s.carbG))
            assertTrue(PlanWarning.CarbsNegative(shortfallKcal = 768 + 2880 - 1960) in s.warnings)
            assertTrue(s.requiresConfirmation)
        }

    @Test
    fun aPaceAboveTheSafeShareOfTheTrendWeightNeedsConfirmation() =
        runTest {
            // Cut 1.5 kg/week at 80 kg is 1.875 % of the weight per week, above the 1 % limit.
            customPlan(goal = GoalType.CUT, rate = -1.5, tdee = 2759.0, target = 2000)
            steadyWeightAndIntake(2000.0)

            val s = proposal()

            assertTrue(s.warnings.any { it is PlanWarning.RateTooAggressive && it.limitPercentPerWeek == 1.0 })
            assertTrue(s.requiresConfirmation)
        }

    @Test
    fun aBelowFloorConfirmationOfThePlanIsNotInheritedByTheProposal() =
        runTest {
            // Cut 1.5 kg/week from TDEE 2759 wants 2609 - 1650 = 959 kcal; BMR 1780 is the floor. The plan's old
            // "below the floor, confirmed" must not let the proposal go there.
            customPlan(goal = GoalType.CUT, rate = -1.5, tdee = 2759.0, target = 2000, belowFloor = true)
            steadyWeightAndIntake(2000.0)

            val s = proposal()
            assertEquals(1780, s.proposedKcal)
            assertTrue(s.warnings.any { it is PlanWarning.BelowFloor && it.clamped })

            val saved = accept(s).successOrFail()
            assertFalse(saved.belowFloorConfirmed)
        }

    @Test
    fun acceptingSavesANewPlanFromTodayThroughTheProfileRepository() =
        runTest {
            val old = planFromTwoWeeksAgo()
            env.guard.onLogin("user-1")
            steadyWeightAndIntake(2000.0)
            val s = proposal()
            val opsBefore = env.outbox().size

            val saved = accept(s).successOrFail()

            assertEquals(LocalDate(2026, 3, 10), saved.validFrom)
            assertTrue(saved.id != old.id)
            assertEquals(2610, saved.kcalTarget)
            assertEquals(2609.0, saved.tdee, 1e-6)
            assertEquals(1780.0, saved.bmr, 1e-9)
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
            accept(proposal()).successOrFail()

            assertEquals(NormSuggestionState.NotDue(LocalDate(2026, 3, 17)), suggest())
        }

    @Test
    fun aProposalIsStaleWhenThePlanChangedOrItIsFromAnotherDay() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            val s = proposal()

            assertEquals(STALE_SUGGESTION, field(accept(s.copy(basedOnPlanId = "other"))))
            assertEquals(STALE_SUGGESTION, field(accept(s.copy(basedOnPlanUpdatedAt = s.basedOnPlanUpdatedAt + 1))))
            assertEquals(STALE_SUGGESTION, field(accept(s.copy(effectiveFrom = LocalDate(2026, 3, 9)))))
            assertEquals(
                2760,
                env.profiles
                    .observePlanFor(LocalDate(2026, 3, 10))
                    .first()
                    ?.kcalTarget,
            )
        }

    @Test
    fun aPlanEditedBetweenTheProposalAndTheAcceptanceIsNeverOverwritten() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            val s = proposal()
            // The user re-saves today's plan (another goal) before tapping "accept".
            env.savePlan(PlanInput(Sex.MALE, 30, 180.0, 80.0, ActivityLevel.HIGH, 0.0)).successOrFail()
            val edited = env.profiles.observePlanFor(LocalDate(2026, 3, 10)).first()

            assertEquals(STALE_SUGGESTION, field(accept(s)))
            assertEquals(edited, env.profiles.observePlanFor(LocalDate(2026, 3, 10)).first())
        }

    @Test
    fun aProfilePulledBetweenTheProposalAndTheAcceptanceIsNeverOverwritten() =
        runTest {
            planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            val s = proposal()
            // A pull brings a newer profile (another device changed it): only the profile row moves.
            env.driver.execute(null, "UPDATE user_profile SET updated_at = updated_at + 1, height_cm = 175", 0)
            val before = env.profiles.observeProfile().first()

            assertEquals(STALE_SUGGESTION, field(accept(s)))
            assertEquals(before, env.profiles.observeProfile().first())
            assertEquals(
                2760,
                env.profiles
                    .observePlanFor(LocalDate(2026, 3, 10))
                    .first()
                    ?.kcalTarget,
            )
        }

    @Test
    fun aProposalOutsideTheServerBoundsIsRefusedAndNothingIsStored() =
        runTest {
            val old = planFromTwoWeeksAgo()
            steadyWeightAndIntake(2000.0)
            val s = proposal()

            assertEquals(PlanField.OUT_OF_BOUNDS, field(accept(s.copy(proposedKcal = 14_000))))
            assertEquals(PlanField.OUT_OF_BOUNDS, field(accept(s.copy(tdeeNew = 13_000.0))))
            assertEquals(old, env.profiles.observePlanFor(LocalDate(2026, 3, 10)).first())
        }

    @Test
    fun acceptingWithoutAProfileOrPlanIsNotFound() =
        runTest {
            val s =
                NormSuggestion(
                    "p",
                    1,
                    1,
                    LocalDate(2026, 3, 10),
                    2000,
                    1900,
                    100,
                    60,
                    200,
                    1900.0,
                    1850.0,
                    1700.0,
                    80.0,
                    windowStart,
                    LocalDate(2026, 3, 9),
                    emptyList(),
                    emptyList(),
                    false,
                    avgIntakeKcal = 2000.0,
                    trendStartKg = 80.0,
                    trendEndKg = 80.0,
                    completeDays = 14,
                    weighInsInWindow = 14,
                    calculatedKcal = 1900,
                    dailyDeltaKcal = -100.0,
                    floorKcal = 1500,
                    trendSpanDays = 13,
                    tdeePrevious = 1900.0,
                    tdeeSmoothed = 1850.0,
                    rateKgPerWeek = 0.0,
                )

            assertIs<DomainError.NotFound>(assertIs<DomainResult.Failure>(accept(s)).error)
        }
}

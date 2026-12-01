package app.vyta.shared.goals

import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Suppress("LongParameterList", "NestedBlockDepth")
class AdaptiveTdeeTest {
    // Window end = day 100, N = 14 -> window days 87..100.
    private val end = 100

    // Weigh-ins on days 87, 91, 95, 99 with weights 80, 79, 79, 78 (gap 4 days each).
    // Time-aware EMA, alpha 0.1: alphaEff = 1 - 0.9^4 = 1 - 0.6561 = 0.3439
    //   d87 = 80
    //   d91 = 80 + 0.3439 * (79 - 80)                  = 79.6561
    //   d95 = 79.6561 + 0.3439 * (79 - 79.6561)        = 79.6561 - 0.22563279 = 79.43046721
    //   d99 = 79.43046721 + 0.3439 * (78 - 79.43046721) = 79.43046721 - 0.49193767 = 78.93852954
    // trend delta = 78.93852954 - 80 = -1.06147046 over 12 days
    // -(-1.06147046) * 7700 / 12 = 8173.32257 / 12 = +681.11021 kcal/day on top of the average intake
    private val weighIns =
        listOf(
            WeighIn(87, 480, 80.0),
            WeighIn(91, 480, 79.0),
            WeighIn(95, 480, 79.0),
            WeighIn(99, 480, 78.0),
        )
    private val extra = 681.11021

    private fun diary(
        kcal: Double,
        days: IntRange = 87..100,
        marked: Boolean = false,
    ) = days.map { DiaryDay(it, kcal, marked) }

    private fun run(
        diary: List<DiaryDay>,
        weighIns: List<WeighIn> = this.weighIns,
        prev: Double = 2500.0,
        bmr: Double = 1780.0,
        sex: Sex = Sex.MALE,
        rate: Double = -0.5,
        allowBelowFloor: Boolean = false,
    ) = AdaptiveTdee.recompute(
        weighIns = weighIns,
        diary = diary,
        windowEndDay = end,
        previousTdee = prev,
        bmr = bmr,
        sex = sex,
        rateKgPerWeek = rate,
        previousTargetKcal = KcalRounding.toNearestTen(prev + rate * 7700.0 / 7.0),
        allowBelowFloor = allowBelowFloor,
    )

    private fun updated(
        diary: List<DiaryDay>,
        weighIns: List<WeighIn> = this.weighIns,
        prev: Double = 2500.0,
        bmr: Double = 1780.0,
        sex: Sex = Sex.MALE,
        rate: Double = -0.5,
        allowBelowFloor: Boolean = false,
    ) = assertIs<TdeeResult.Updated>(run(diary, weighIns, prev, bmr, sex, rate, allowBelowFloor))

    // ---- EMA ----

    @Test
    fun emaSequenceWithGapsAndDuplicateSameDayWeighIns() {
        val trend =
            WeightTrend.compute(
                listOf(
                    WeighIn(5, 480, 80.0),
                    WeighIn(1, 1200, 79.0), // evening weigh-in on day 1 listed first: ignored
                    WeighIn(1, 480, 80.0),
                    WeighIn(4, 480, 79.0),
                ),
            )
        // weights by day: d1 = 80, d4 = 79, d5 = 80
        // d1 = 80
        // d4: gap 3 -> alphaEff = 1 - 0.9^3 = 0.271; 80 + 0.271 * (79 - 80) = 79.729
        // d5: gap 1 -> alphaEff = 0.1;           79.729 + 0.1 * (80 - 79.729) = 79.7561
        assertEquals(listOf(1, 4, 5), trend.map { it.day })
        assertEquals(80.0, trend[0].trendKg, 1e-9)
        assertEquals(79.729, trend[1].trendKg, 1e-9)
        assertEquals(79.7561, trend[2].trendKg, 1e-9)
    }

    @Test
    fun emaDailyWeighInsEqualPlainEma() {
        val trend = WeightTrend.compute(listOf(WeighIn(1, 0, 80.0), WeighIn(2, 0, 79.0), WeighIn(3, 0, 79.0)))
        // d2 = 80 + 0.1 * (-1) = 79.9; d3 = 79.9 + 0.1 * (79 - 79.9) = 79.81
        assertEquals(79.9, trend[1].trendKg, 1e-9)
        assertEquals(79.81, trend[2].trendKg, 1e-9)
    }

    @Test
    fun emaEmptyAndSingle() {
        assertTrue(WeightTrend.compute(emptyList()).isEmpty())
        assertEquals(70.5, WeightTrend.compute(listOf(WeighIn(3, 0, 70.5))).single().trendKg, 1e-9)
    }

    // ---- recompute: core ----

    @Test
    fun happyPath() {
        // avg intake 2200 -> obs = 2200 + 681.11021 = 2881.11021
        // new = 0.7 * 2500 + 0.3 * 2881.11021 = 1750 + 864.33306 = 2614.33306 (change +114.3, no clamp)
        // raw target = 2614.33306 - 550 = 2064.33 -> nearest 10 = 2060; previous target = 2500 - 550 = 1950
        // target change = 110 <= 150 -> no confirmation needed
        val r = updated(diary(2200.0))
        assertEquals(2200.0 + extra, r.tdeeObserved, 1e-4)
        assertEquals(2614.33306, r.tdeeNew, 1e-4)
        assertEquals(2614, r.tdeeNewKcal)
        assertEquals(-550.0, r.dailyDeltaKcal, 1e-9)
        assertEquals(2060, r.proposedTargetKcal)
        assertFalse(r.limitedByWeeklyChange)
        assertFalse(r.limitedByBmrRange)
        assertFalse(r.bmrBoundOverrodeWeeklyLimit)
        assertFalse(r.requiresConfirmation)
        assertTrue(r.warnings.isEmpty())
    }

    @Test
    fun maintenanceAndGainRates() {
        // r = 0: raw = 2614.33 -> 2610 (previous target 2500, change 110)
        assertEquals(2610, updated(diary(2200.0), rate = 0.0).proposedTargetKcal)
        // r = +0.5: delta +550 -> 3164.33 -> 3160 (previous target 3050, change 110)
        val gain = updated(diary(2200.0), rate = 0.5)
        assertEquals(550.0, gain.dailyDeltaKcal, 1e-9)
        assertEquals(3160, gain.proposedTargetKcal)
        assertFalse(gain.requiresConfirmation)
    }

    @Test
    fun onlyCompleteDaysCountTowardAverageIntake() {
        // 12 complete days at 2200 + 2 incomplete days (99, 100) at 500 kcal not marked -> ignored
        val days = diary(2200.0, 87..98) + diary(500.0, 99..100)
        assertEquals(2200.0 + extra, updated(days).tdeeObserved, 1e-4)
    }

    @Test
    fun lowIntakeDaysCountWhenMarkedComplete() {
        // 10 unmarked days at 2200 + 4 marked days at 800 -> avg = (22000 + 3200) / 14 = 1800
        val days = diary(2200.0, 87..96) + diary(800.0, 97..100, marked = true)
        assertEquals(1800.0 + extra, updated(days).tdeeObserved, 1e-4)
    }

    @Test
    fun dayAtExactly1200UnmarkedIsComplete() {
        // 10 days at exactly 1200 (complete) + 4 days at 1199.99 (incomplete) -> 10 complete, avg 1200
        val days = diary(1200.0, 87..96) + diary(1199.99, 97..100)
        assertEquals(1200.0 + extra, updated(days, bmr = 1000.0).tdeeObserved, 1e-4)
        // 9 + 5 -> not enough
        val short = diary(1200.0, 87..95) + diary(1199.99, 96..100)
        val result = assertIs<TdeeResult.Insufficient>(run(short, bmr = 1000.0))
        assertEquals(InsufficientReason.TooFewCompleteDays(9, 10), result.reason)
    }

    @Test
    fun duplicateDiaryRowsOfOneDayAreMerged() {
        // day 87 split into 1000 + 1200 -> 2200 (complete only because of the sum)
        val split = diary(2200.0, 88..100) + listOf(DiaryDay(87, 1000.0, false), DiaryDay(87, 1200.0, false))
        assertEquals(2200.0 + extra, updated(split).tdeeObserved, 1e-4)
        // day 87 rows 500 + 300 (one marked) -> 800, complete; avg = (13 * 2200 + 800) / 14 = 2100
        val marked = diary(2200.0, 88..100) + listOf(DiaryDay(87, 500.0, false), DiaryDay(87, 300.0, true))
        assertEquals(2100.0 + extra, updated(marked).tdeeObserved, 1e-4)
    }

    @Test
    fun severalWeighInsInOneDayInsideRecomputeUseTheFirst() {
        val noisy = weighIns + listOf(WeighIn(91, 1200, 70.0), WeighIn(95, 1300, 90.0))
        val base = updated(diary(2200.0))
        val r = updated(diary(2200.0), weighIns = noisy)
        assertEquals(base.tdeeNew, r.tdeeNew, 1e-9)
    }

    @Test
    fun priorHistoryContinuesTheTrend() {
        // d80 = 82 (before window), then d87: gap 7 -> alphaEff = 1 - 0.9^7 = 0.5217031
        // d87 = 82 + 0.5217031 * (80 - 82) = 80.9565938, then gaps of 4 days (alphaEff 0.3439)
        fun step(
            prev: Double,
            w: Double,
            gap: Int,
        ) = prev + (1.0 - 0.9.pow(gap)) * (w - prev)
        val d87 = step(82.0, 80.0, 7)
        val d91 = step(d87, 79.0, 4)
        val d95 = step(d91, 79.0, 4)
        val d99 = step(d95, 78.0, 4)
        assertEquals(80.9565938, d87, 1e-6)
        val withPrior = listOf(WeighIn(80, 480, 82.0)) + weighIns
        val r = updated(diary(2200.0), weighIns = withPrior)
        assertEquals(2200.0 + (d87 - d99) * 7700.0 / 12.0, r.tdeeObserved, 1e-6)
    }

    // ---- window boundaries ----

    @Test
    fun entriesOutsideTheWindowAreIgnored() {
        val base = updated(diary(2200.0))
        // day 86 = windowStart - 1 (excluded diary row), day 101 = windowEnd + 1 (ignored diary row + weigh-in)
        val noisy = diary(2200.0) + listOf(DiaryDay(86, 9999.0, true), DiaryDay(101, 14000.0, true))
        val r = updated(noisy, weighIns = weighIns + WeighIn(101, 480, 50.0))
        assertEquals(base.tdeeObserved, r.tdeeObserved, 1e-9)
        assertEquals(base.proposedTargetKcal, r.proposedTargetKcal)
    }

    @Test
    fun weighInOnWindowStartMinusOneDoesNotCount() {
        // weigh-ins on 86 (outside), 91, 95, 99 -> only 3 inside the window
        val shifted = listOf(WeighIn(86, 480, 80.0)) + weighIns.drop(1)
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0), weighIns = shifted))
        assertEquals(InsufficientReason.TooFewWeighIns(3, 4), result.reason)
    }

    @Test
    fun weighInOnWindowStartCounts() {
        // base has a weigh-in on day 87 = windowStart; it counts (4 in window)
        assertIs<TdeeResult.Updated>(run(diary(2200.0)))
    }

    // ---- clamps ----

    @Test
    fun clampsUpwardTo150AndExactly150ChangeNeedsNoConfirmation() {
        // obs = 3500 + 681.11 = 4181.11; new = 1750 + 1254.33 = 3004.33 (+504) -> 2650 (exactly +150)
        // raw target = 2650 - 550 = 2100; previous target 1950 -> change exactly 150 (not > 150)
        val r = updated(diary(3500.0))
        assertEquals(2650.0, r.tdeeNew, 1e-9)
        assertEquals(2100, r.proposedTargetKcal)
        assertTrue(r.limitedByWeeklyChange)
        assertFalse(r.limitedByBmrRange)
        assertFalse(r.bmrBoundOverrodeWeeklyLimit)
        assertFalse(r.requiresConfirmation)
    }

    @Test
    fun clampsDownwardTo150() {
        // days marked complete. obs = 1000 + 681.11 = 1681.11; new = 1750 + 504.33 = 2254.33 (-245.7) -> 2350
        // raw target = 2350 - 550 = 1800 >= floor 1780; previous target 1950 -> change exactly -150
        val r = updated(diary(1000.0, marked = true))
        assertEquals(2350.0, r.tdeeNew, 1e-9)
        assertEquals(1800, r.proposedTargetKcal)
        assertTrue(r.limitedByWeeklyChange)
        assertFalse(r.requiresConfirmation)
    }

    @Test
    fun bmrLowerBoundIsAppliedAndProposalStillRespectsFloor() {
        // BMR 1780 -> range [1958, 4450]. prev 2000, intake 1000 (marked complete): obs = 1681.11
        // new = 1400 + 504.33 = 1904.33; weekly range [1850, 2150] keeps it; BMR*1.1 = 1958 wins
        // raw target = 1958 - 550 = 1408 < floor 1780 -> proposal 1780 with warning, confirmation required
        val r = updated(diary(1000.0, marked = true), prev = 2000.0)
        assertEquals(1958.0, r.tdeeNew, 1e-9)
        assertTrue(r.limitedByBmrRange)
        assertFalse(r.limitedByWeeklyChange)
        assertFalse(r.bmrBoundOverrodeWeeklyLimit) // |1958 - 2000| = 42
        assertEquals(1780, r.proposedTargetKcal)
        assertEquals(listOf<PlanWarning>(PlanWarning.BelowFloor(1408, 1780, clamped = true)), r.warnings)
        assertTrue(r.requiresConfirmation)
    }

    @Test
    fun bmrUpperBoundIsApplied() {
        // BMR 1000 -> range [1100, 2500]. prev 2480, intake 3500: obs = 4181.11
        // new = 1736 + 1254.33 = 2990.33; weekly clamp -> 2630; BMR*2.5 = 2500 wins (change only +20)
        val r = updated(diary(3500.0), prev = 2480.0, bmr = 1000.0)
        assertEquals(2500.0, r.tdeeNew, 1e-9)
        assertTrue(r.limitedByBmrRange)
        assertFalse(r.bmrBoundOverrodeWeeklyLimit)
    }

    @Test
    fun bmrBoundOverridingWeeklyLimitRequiresConfirmation() {
        // stale prev 1500 while BMR 1780 -> range min 1958. obs = 2881.11; new = 1050 + 864.33 = 1914.33
        // weekly clamp [1350, 1650] -> 1650; range min 1958 wins: change +458 > 150 (safety bound wins)
        // r = 0: raw 1958 -> 1960 >= floor 1780
        val r = updated(diary(2200.0), prev = 1500.0, rate = 0.0)
        assertEquals(1958.0, r.tdeeNew, 1e-9)
        assertTrue(r.bmrBoundOverrodeWeeklyLimit)
        assertTrue(r.requiresConfirmation)
        assertEquals(1960, r.proposedTargetKcal)
    }

    // ---- floor (judge cases) ----

    private val judgeWeighIns =
        listOf(
            WeighIn(87, 480, 60.0),
            WeighIn(90, 480, 59.8),
            WeighIn(94, 480, 59.9),
            WeighIn(97, 480, 59.5),
            WeighIn(100, 480, 59.4),
        )

    // Female BMR 1330.25 (floor 1340), prev TDEE 1600, 14 complete days at 1300 kcal.
    // EMA: d87 = 60; d90 (gap 3, a=0.271) = 60 + 0.271*(-0.2) = 59.9458
    //   d94 (gap 4, a=0.3439) = 59.9458 + 0.3439*(59.9 - 59.9458) = 59.93005
    //   d97 (gap 3) = 59.93005 + 0.271*(59.5 - 59.93005) = 59.81351
    //   d100 (gap 3) = 59.81351 + 0.271*(59.4 - 59.81351) = 59.70145
    // trend delta = -0.29855 over 13 days -> +0.29855*7700/13 = +176.83 -> obs = 1476.83
    // new = 1120 + 443.05 = 1563.05 (within +-150 of 1600 and the BMR range [1463.3, 3325.6])
    @Test
    fun judgeCaseAggressiveCutProposalIsFlooredAt1340() {
        // r = -0.75 -> delta -825 -> raw 738.05 -> 738 < 1340 -> proposal 1340
        val r = updated(diary(1300.0), judgeWeighIns, prev = 1600.0, bmr = 1330.25, sex = Sex.FEMALE, rate = -0.75)
        assertEquals(1563.05, r.tdeeNew, 0.01)
        assertEquals(1340, r.proposedTargetKcal)
        assertEquals(listOf<PlanWarning>(PlanWarning.BelowFloor(738, 1340, clamped = true)), r.warnings)
        assertTrue(r.requiresConfirmation)
    }

    @Test
    fun judgeCaseMildCutProposalIsFlooredAt1340() {
        // r = -0.5 -> delta -550 -> raw 1013.05 -> 1013 < 1340 -> proposal 1340
        val r = updated(diary(1300.0), judgeWeighIns, prev = 1600.0, bmr = 1330.25, sex = Sex.FEMALE, rate = -0.5)
        assertEquals(1340, r.proposedTargetKcal)
        assertEquals(listOf<PlanWarning>(PlanWarning.BelowFloor(1013, 1340, clamped = true)), r.warnings)
        assertTrue(r.requiresConfirmation)
    }

    @Test
    fun allowBelowFloorKeepsRawButStillRequiresConfirmation() {
        val r =
            updated(
                diary(1300.0),
                judgeWeighIns,
                prev = 1600.0,
                bmr = 1330.25,
                sex = Sex.FEMALE,
                rate = -0.75,
                allowBelowFloor = true,
            )
        // raw 738.05 -> 740 is below the hard minimum -> 1000 (never lower, even if allowed)
        assertEquals(1000, r.proposedTargetKcal)
        assertEquals(
            listOf(PlanWarning.BelowFloor(738, 1340, clamped = false), PlanWarning.BelowHardMinimum(738, 1000)),
            r.warnings,
        )
        assertTrue(r.requiresConfirmation)
    }

    @Test
    fun maleAbsoluteFloorUsedInRecompute() {
        // BMR 1000 male: floor = max(1000, 1500) = 1500. prev 2000, intake 2200: new = 1400 + 864.33 = 2264.33
        // -> weekly clamp 2150; raw = 2150 - 1100 (r = -1.0) = 1050 < 1500 -> 1500
        val r = updated(diary(2200.0), prev = 2000.0, bmr = 1000.0, rate = -1.0)
        assertEquals(1500, r.proposedTargetKcal)
    }

    // ---- insufficient data ----

    @Test
    fun insufficientWeighIns() {
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0), weighIns = weighIns.take(3)))
        assertEquals(InsufficientReason.TooFewWeighIns(found = 3, required = 4), result.reason)
    }

    @Test
    fun multipleWeighInsSameDayCountOnce() {
        val dup = weighIns.take(3) + WeighIn(95, 900, 78.5)
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0), weighIns = dup))
        assertEquals(InsufficientReason.TooFewWeighIns(found = 3, required = 4), result.reason)
    }

    @Test
    fun insufficientCompleteDays() {
        // 9 days at 2200 + 5 days at 900 (unmarked, < 1200) -> 9 complete days
        val days = diary(2200.0, 87..95) + diary(900.0, 96..100)
        val result = assertIs<TdeeResult.Insufficient>(run(days))
        assertEquals(InsufficientReason.TooFewCompleteDays(found = 9, required = 10), result.reason)
    }

    @Test
    fun windowShorterThanTenDays() {
        // data only from day 93 -> 93..100 = 8 days
        val shortWeighIns =
            listOf(
                WeighIn(93, 480, 80.0),
                WeighIn(95, 480, 79.8),
                WeighIn(97, 480, 79.7),
                WeighIn(99, 480, 79.6),
            )
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0, 93..100), weighIns = shortWeighIns))
        assertEquals(InsufficientReason.WindowTooShort(availableDays = 8, requiredDays = 10), result.reason)
    }

    @Test
    fun noDataAtAll() {
        val result = assertIs<TdeeResult.Insufficient>(run(emptyList(), weighIns = emptyList()))
        assertEquals(InsufficientReason.WindowTooShort(0, 10), result.reason)
    }

    // ---- invalid input ----

    @Test
    fun invalidInputsAreTypedErrors() {
        val d = diary(2200.0)

        fun err(r: TdeeResult) = assertIs<TdeeResult.Invalid>(r).error
        assertEquals(InputError.BMR, err(run(d, bmr = Double.NaN)))
        assertEquals(InputError.BMR, err(run(d, bmr = 0.0)))
        assertEquals(InputError.BMR, err(run(d, bmr = -5.0)))
        assertEquals(InputError.BMR, err(run(d, bmr = Double.POSITIVE_INFINITY)))
        assertEquals(InputError.PREVIOUS_TDEE, err(run(d, prev = Double.NaN)))
        assertEquals(InputError.PREVIOUS_TDEE, err(run(d, prev = -1.0)))
        assertEquals(InputError.PREVIOUS_TDEE, err(run(d, prev = Double.POSITIVE_INFINITY)))
        assertEquals(InputError.RATE, err(run(d, rate = Double.NaN)))
        assertEquals(InputError.WEIGH_IN, err(run(d, weighIns = weighIns + WeighIn(92, 0, 29.9))))
        assertEquals(InputError.WEIGH_IN, err(run(d, weighIns = weighIns + WeighIn(92, 0, Double.NaN))))
        assertEquals(InputError.INTAKE, err(run(d + DiaryDay(86, -1.0, false))))
        assertEquals(InputError.INTAKE, err(run(d + DiaryDay(86, 15000.1, false))))
        assertEquals(InputError.INTAKE, err(run(d + DiaryDay(86, Double.NaN, false))))
    }

    // ---- property-style grid ----

    @Test
    fun gridProposalNeverBelowFloorAndTdeeStepRespected() {
        for (sex in Sex.entries) {
            for (bmr in listOf(1200.0, 1600.0, 2000.0)) {
                for (prev in listOf(1500.0, 2200.0, 3000.0)) {
                    for (intake in listOf(1300.0, 2000.0, 3500.0)) {
                        for (rate in listOf(-1.0, -0.5, 0.0, 0.4)) {
                            val r = updated(diary(intake), prev = prev, bmr = bmr, sex = sex, rate = rate)
                            val label = "sex=$sex bmr=$bmr prev=$prev intake=$intake rate=$rate"
                            val floor = KcalRounding.ceilToTen(maxOf(bmr, if (sex == Sex.FEMALE) 1200.0 else 1500.0))
                            assertTrue(r.proposedTargetKcal >= floor, "floor: $label")
                            assertEquals(0, r.proposedTargetKcal % 10, "multiple of 10: $label")
                            assertTrue(r.tdeeNew >= bmr * 1.1 - 1e-9 && r.tdeeNew <= bmr * 2.5 + 1e-9, "range: $label")
                            assertTrue(
                                abs(r.tdeeNew - prev) <= 150.0 + 1e-9 || r.bmrBoundOverrodeWeeklyLimit,
                                "step: $label",
                            )
                            if (r.bmrBoundOverrodeWeeklyLimit) assertTrue(r.requiresConfirmation, "confirm: $label")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun hardMinimumAppliesEvenWhenBelowFloorIsAllowed() {
        // BMR 800 -> range [880, 2000]; prev 1100, intake 2200: new = 770 + 0.3 * 2881.11 = 1634.33
        // weekly clamp [950, 1250] -> 1250; r = -1.0 -> delta -1100 -> raw 150 -> hard minimum 1000
        val r =
            updated(diary(2200.0), prev = 1100.0, bmr = 800.0, sex = Sex.FEMALE, rate = -1.0, allowBelowFloor = true)
        assertEquals(1000, r.proposedTargetKcal)
        assertTrue(PlanWarning.BelowHardMinimum(150, 1000) in r.warnings)
        assertTrue(r.requiresConfirmation)
    }

    @Test
    fun previousTargetDrivesConfirmation() {
        fun requires(active: Int) =
            assertIs<TdeeResult.Updated>(
                AdaptiveTdee.recompute(
                    weighIns = weighIns,
                    diary = diary(2200.0),
                    windowEndDay = end,
                    previousTdee = 2500.0,
                    bmr = 1780.0,
                    sex = Sex.MALE,
                    rateKgPerWeek = -0.5,
                    previousTargetKcal = active,
                ),
            ).requiresConfirmation
        // proposal is 2060
        assertTrue(requires(1800)) // change 260
        assertTrue(requires(1900)) // change 160
        assertFalse(requires(1910)) // change exactly 150
        assertFalse(requires(2060))
    }

    // ---- Evidence for the "why" line (ADR-0015 G2) ----

    @Test
    fun updatedCarriesTheEvidenceTheNormWasBuiltOn() {
        val r = updated(diary(2000.0))

        assertEquals(2000.0, r.avgIntakeKcal, 1e-9)
        assertEquals(80.0, r.trendStartKg, 1e-9)
        assertEquals(78.93852954, r.trendEndKg, 1e-6)
        assertEquals(14, r.completeDays)
        assertEquals(4, r.weighInsInWindow)
    }

    @Test
    fun evidenceCountsOnlyCompleteDaysAndDistinctWeighInDaysInTheWindow() {
        // Four of the fourteen days are below the 1200 kcal mark and not marked: they are not complete days.
        val diary = diary(2000.0, 87..96) + diary(900.0, 97..100)
        val twoOnDayNinetyNine = weighIns + WeighIn(99, 1200, 77.0) + WeighIn(60, 480, 81.0)

        val r = updated(diary, twoOnDayNinetyNine)

        assertEquals(10, r.completeDays)
        assertEquals(4, r.weighInsInWindow)
        assertEquals(2000.0, r.avgIntakeKcal, 1e-9)
    }
}

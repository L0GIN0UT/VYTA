package app.vyta.shared.goals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanCalculatorTest {
    private val male = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 80.0)
    private val female = BodyProfile(Sex.FEMALE, ageYears = 28, heightCm = 165.0, weightKg = 60.0)

    private fun plan(
        profile: BodyProfile,
        activity: ActivityLevel,
        rate: Double,
        macros: MacroSettings = MacroSettings(),
        allowBelowFloor: Boolean = false,
    ): Plan =
        assertIs<PlanResult.Success>(
            PlanCalculator.initialPlan(profile, activity, rate, macros, allowBelowFloor),
        ).plan

    @Test
    fun aRateBeyondTheHardBoundsIsRejectedNotJustWarned() {
        fun result(rate: Double) = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, rate)

        assertEquals(PlanResult.Invalid(InputError.RATE), result(-1.6))
        assertEquals(PlanResult.Invalid(InputError.RATE), result(1.1))
        assertIs<PlanResult.Success>(result(-1.5))
        assertIs<PlanResult.Success>(result(1.0))
    }

    @Test
    fun effectiveRateIsTheDeficitOfTheFinalTargetNotTheRequestedRate() {
        val heavy = plan(male, ActivityLevel.MODERATE, -0.5)
        assertEquals(-0.5, heavy.effectiveRateKgPerWeek(GoalsConfig()), 0.02)

        // 52 kg, sedentary: -0.75 kg/week is clamped up to the 1210 kcal floor, so the real pace is about -0.22.
        val small = BodyProfile(Sex.FEMALE, ageYears = 30, heightCm = 160.0, weightKg = 52.0)
        val clamped = plan(small, ActivityLevel.SEDENTARY, -0.75)
        assertEquals(1210, clamped.kcalTarget)
        assertEquals(-0.22, clamped.effectiveRateKgPerWeek(GoalsConfig()), 0.01)
    }

    @Test
    fun bmrMale() {
        // 10*80 + 6.25*180 - 5*30 + 5 = 800 + 1125 - 150 + 5 = 1780
        assertEquals(1780.0, Bmr.of(male), 1e-9)
    }

    @Test
    fun bmrFemale() {
        // 10*60 + 6.25*165 - 5*28 - 161 = 600 + 1031.25 - 140 - 161 = 1330.25
        assertEquals(1330.25, Bmr.of(female), 1e-9)
    }

    @Test
    fun activityMultipliers() {
        assertEquals(
            listOf(1.2, 1.375, 1.55, 1.725, 1.9),
            ActivityLevel.entries.map { it.multiplier },
        )
    }

    @Test
    fun tdeeMaleModerate() {
        // 1780 * 1.55 = 2759
        assertEquals(2759.0, Tdee.initial(1780.0, ActivityLevel.MODERATE), 1e-9)
    }

    @Test
    fun tdeeFemaleLight() {
        // 1330.25 * 1.375 = 1829.09375
        assertEquals(1829.09375, Tdee.initial(1330.25, ActivityLevel.LIGHT), 1e-9)
    }

    @Test
    fun dailyDelta() {
        // -0.5 * 7700 / 7 = -550
        assertEquals(-550.0, GoalsConfig().dailyDelta(-0.5), 1e-9)
        assertEquals(550.0, GoalsConfig().dailyDelta(0.5), 1e-9)
        assertEquals(0.0, GoalsConfig().dailyDelta(0.0), 1e-9)
    }

    @Test
    fun goalTypeFromRate() {
        assertEquals(GoalType.CUT, GoalType.fromRate(-0.3))
        assertEquals(GoalType.MAINTAIN, GoalType.fromRate(0.0))
        assertEquals(GoalType.GAIN, GoalType.fromRate(0.2))
    }

    @Test
    fun ageFromBirthDate() {
        val birth = CalendarDate(1995, 6, 15)
        assertEquals(30, birth.yearsUntil(CalendarDate(2026, 6, 14)))
        assertEquals(31, birth.yearsUntil(CalendarDate(2026, 6, 15)))
    }

    @Test
    fun displayRoundingTiesGoUpAndFloorGoesUp() {
        assertEquals(2160, KcalRounding.toNearestTen(2155.0))
        assertEquals(2150, KcalRounding.toNearestTen(2154.99))
        assertEquals(2150, KcalRounding.toNearestTen(2153.0))
        assertEquals(2150, KcalRounding.toNearestTen(2145.0))
        assertEquals(1340, KcalRounding.ceilToTen(1330.25))
        assertEquals(1780, KcalRounding.ceilToTen(1780.0))
        assertEquals(1790, KcalRounding.ceilToTen(1780.01))
    }

    @Test
    fun maleCutPlanWithMacroSplit() {
        val plan = plan(male, ActivityLevel.MODERATE, -0.5)
        // raw target = 2759 - 550 = 2209 -> nearest 10 = 2210
        // protein = 1.8*80 = 144 g (576 kcal); fat = 0.8*80 = 64 g (576 kcal)
        // carbs = (2210 - 576 - 576) / 4 = 1058 / 4 = 264.5 -> 265 g (ties up)
        assertEquals(GoalType.CUT, plan.goalType)
        assertEquals(1780.0, plan.bmr, 1e-9)
        assertEquals(2759.0, plan.tdee, 1e-9)
        assertEquals(-550.0, plan.dailyDeltaKcal, 1e-9)
        assertEquals(2210, plan.kcalTarget)
        assertEquals(144, plan.proteinG)
        assertEquals(64, plan.fatG)
        assertEquals(265, plan.carbG)
        assertTrue(plan.warnings.isEmpty())
    }

    @Test
    fun femaleMaintenancePlan() {
        val plan = plan(female, ActivityLevel.LIGHT, 0.0)
        // raw = 1829.09375 -> 1830
        // protein = 108 g (432 kcal); fat = 48 g (432 kcal); carbs = (1830 - 864) / 4 = 241.5 -> 242
        assertEquals(GoalType.MAINTAIN, plan.goalType)
        assertEquals(1830, plan.kcalTarget)
        assertEquals(108, plan.proteinG)
        assertEquals(48, plan.fatG)
        assertEquals(242, plan.carbG)
        assertTrue(plan.warnings.isEmpty())
    }

    @Test
    fun customMacros() {
        val plan = plan(male, ActivityLevel.MODERATE, 0.0, MacroSettings(2.0, 1.0))
        // raw 2759 -> 2760; protein 160 g (640); fat 80 g (720); carbs = (2760 - 1360) / 4 = 350
        assertEquals(2760, plan.kcalTarget)
        assertEquals(160, plan.proteinG)
        assertEquals(80, plan.fatG)
        assertEquals(350, plan.carbG)
    }

    @Test
    fun macroSettingsValidityIsNanSafe() {
        assertEquals(false, MacroSettings(proteinGPerKg = 1.1).isValid)
        assertEquals(false, MacroSettings(proteinGPerKg = 2.5).isValid)
        assertEquals(false, MacroSettings(fatGPerKg = 0.5).isValid)
        assertEquals(false, MacroSettings(proteinGPerKg = Double.NaN).isValid)
        assertEquals(false, MacroSettings(fatGPerKg = Double.POSITIVE_INFINITY).isValid)
        assertEquals(true, MacroSettings(1.2, 0.6).isValid)
        assertEquals(true, MacroSettings(2.4, 0.6).isValid)
    }

    @Test
    fun maleBelowBmrFloorIsClamped() {
        val plan = plan(male, ActivityLevel.MODERATE, -1.0)
        // -1.0 kg/wk -> delta -1100 -> 2759 - 1100 = 1659 < floor max(1780, 1500) = 1780 (already a multiple of 10)
        assertEquals(1780, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(requestedKcal = 1659, floorKcal = 1780, clamped = true) in plan.warnings)
        // 1.0/80 = 1.25 %/wk > 1 % -> also aggressive
        assertTrue(plan.warnings.any { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun femaleFloorIsBmrRoundedUpToTen() {
        val plan = plan(female, ActivityLevel.LIGHT, -0.5)
        // 1829.09375 - 550 = 1279.09 -> 1279 < floor max(1330.25, 1200) -> ceil to 10 = 1340
        assertEquals(1340, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1279, 1340, clamped = true) in plan.warnings)
    }

    @Test
    fun rawJustBelowRoundedFloorIsStillClamped() {
        // sedentary female: 1330.25 * 1.2 = 1596.3; rate -0.25 -> -275 -> 1321.3 -> 1321 < 1340 -> 1340
        val plan = plan(female, ActivityLevel.SEDENTARY, -0.25)
        assertEquals(1340, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1321, 1340, clamped = true) in plan.warnings)
    }

    @Test
    fun maleAbsoluteFloor1500AppliesWhenBmrIsLower() {
        val older = BodyProfile(Sex.MALE, ageYears = 60, heightCm = 160.0, weightKg = 60.0)
        // BMR = 600 + 1000 - 300 + 5 = 1305; TDEE = 1305 * 1.2 = 1566; cut -0.25 -> -275 -> 1291
        // floor = max(1305, 1500) = 1500
        val plan = plan(older, ActivityLevel.SEDENTARY, -0.25)
        assertEquals(1500, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1291, 1500, clamped = true) in plan.warnings)
    }

    @Test
    fun allowBelowFloorKeepsTargetButWarns() {
        val plan = plan(male, ActivityLevel.MODERATE, -1.0, allowBelowFloor = true)
        // raw 1659 -> 1660, warning not clamped
        assertEquals(1660, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1659, 1780, clamped = false) in plan.warnings)
    }

    @Test
    fun cutAboveOnePercentIsAggressive() {
        // 80 kg: limit 0.8 kg/wk. -0.9 kg/wk = 1.125 %/wk
        val plan = plan(male, ActivityLevel.VERY_HIGH, -0.9)
        val warning = plan.warnings.filterIsInstance<PlanWarning.RateTooAggressive>().single()
        assertEquals(1.125, warning.ratePercentPerWeek, 1e-9)
        assertEquals(1.0, warning.limitPercentPerWeek, 1e-9)
    }

    @Test
    fun cutExactlyAtLimitIsNotAggressive() {
        val plan = plan(male, ActivityLevel.VERY_HIGH, -0.8)
        assertTrue(plan.warnings.none { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun bulkAboveHalfPercentIsAggressive() {
        // 80 kg: limit 0.4 kg/wk. +0.5 kg/wk = 0.625 %/wk
        val plan = plan(male, ActivityLevel.MODERATE, 0.5)
        val warning = plan.warnings.filterIsInstance<PlanWarning.RateTooAggressive>().single()
        assertEquals(0.625, warning.ratePercentPerWeek, 1e-9)
        assertEquals(0.5, warning.limitPercentPerWeek, 1e-9)
        // raw = 2759 + 550 = 3309 -> 3310
        assertEquals(3310, plan.kcalTarget)
    }

    @Test
    fun bulkAtLimitIsNotAggressive() {
        val plan = plan(male, ActivityLevel.MODERATE, 0.4)
        assertTrue(plan.warnings.none { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun carbsNegativeWhenMacrosExceedCalories() {
        val heavy = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 120.0)
        // BMR = 1200 + 1125 - 150 + 5 = 2180; TDEE = 2180 * 1.2 = 2616; cut -1.0 -> 1516 -> 1520
        // protein 2.4*120 = 288 g (1152); fat 0.8*120 = 96 g (864) -> 2016 kcal
        // carbs = (1520 - 2016) / 4 = -124 -> shortfall 496 kcal, carbs 0
        val plan = plan(heavy, ActivityLevel.SEDENTARY, -1.0, MacroSettings(proteinGPerKg = 2.4), true)
        assertEquals(1520, plan.kcalTarget)
        assertEquals(0, plan.carbG)
        assertTrue(PlanWarning.CarbsNegative(496) in plan.warnings)
    }

    @Test
    fun floorClampAvoidsNegativeCarbs() {
        val heavy = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 120.0)
        // clamped to floor 2180 -> carbs = (2180 - 2016) / 4 = 41
        val plan = plan(heavy, ActivityLevel.SEDENTARY, -1.0, MacroSettings(2.4))
        assertEquals(2180, plan.kcalTarget)
        assertEquals(41, plan.carbG)
        assertTrue(plan.warnings.none { it is PlanWarning.CarbsNegative })
    }

    @Test
    fun minorIsUnsupportedNotAPlan() {
        val minor = male.copy(ageYears = 17)
        val result = PlanCalculator.initialPlan(minor, ActivityLevel.MODERATE, 0.0)
        assertEquals(PlanResult.Unsupported(UnsupportedReason.MINOR), result)
    }

    @Test
    fun inputBoundsAreEnforcedWithTypedErrors() {
        fun err(profile: BodyProfile) = PlanCalculator.initialPlan(profile, ActivityLevel.MODERATE, 0.0)

        assertIs<PlanResult.Success>(err(male.copy(ageYears = 18)))
        assertIs<PlanResult.Success>(err(male.copy(ageYears = 100)))
        assertEquals(PlanResult.Invalid(InputError.AGE), err(male.copy(ageYears = 101)))
        assertIs<PlanResult.Success>(err(male.copy(heightCm = 120.0)))
        assertIs<PlanResult.Success>(err(male.copy(heightCm = 230.0)))
        assertEquals(PlanResult.Invalid(InputError.HEIGHT), err(male.copy(heightCm = 119.9)))
        assertEquals(PlanResult.Invalid(InputError.HEIGHT), err(male.copy(heightCm = 230.1)))
        assertEquals(PlanResult.Invalid(InputError.HEIGHT), err(male.copy(heightCm = Double.NaN)))
        assertIs<PlanResult.Success>(err(male.copy(weightKg = 30.0)))
        assertIs<PlanResult.Success>(err(male.copy(weightKg = 300.0)))
        assertEquals(PlanResult.Invalid(InputError.WEIGHT), err(male.copy(weightKg = 29.9)))
        assertEquals(PlanResult.Invalid(InputError.WEIGHT), err(male.copy(weightKg = 300.1)))
        assertEquals(PlanResult.Invalid(InputError.WEIGHT), err(male.copy(weightKg = Double.POSITIVE_INFINITY)))
    }

    @Test
    fun nonFiniteRateAndMacrosAreTypedErrors() {
        assertEquals(
            PlanResult.Invalid(InputError.RATE),
            PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, Double.NaN),
        )
        assertEquals(
            PlanResult.Invalid(InputError.RATE),
            PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, Double.NEGATIVE_INFINITY),
        )
        assertEquals(
            PlanResult.Invalid(InputError.MACROS),
            PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, 0.0, MacroSettings(Double.NaN)),
        )
        // The fat per kg is capped like the synced rows (GoalsLimits.MAX_G_PER_KG), so a plan can always be synced.
        assertEquals(
            PlanResult.Invalid(InputError.MACROS),
            PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, 0.0, MacroSettings(fatGPerKg = 5.1)),
        )
        assertEquals(
            PlanResult.Invalid(InputError.MACROS),
            PlanCalculator.initialPlan(
                male,
                ActivityLevel.MODERATE,
                0.0,
                MacroSettings(fatGPerKg = Double.POSITIVE_INFINITY),
            ),
        )
    }

    @Test
    fun configValidation() {
        assertFailsWith<IllegalArgumentException> { GoalsConfig(minWeighIns = 1) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(trendAlpha = 0.0) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(trendAlpha = 1.1) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(windowDays = 9, minWindowDays = 10) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(minWindowDays = 1, windowDays = 14) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(previousTdeeWeight = 1.5) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(maxWeeklyChangeKcal = 0.0) }
        assertFailsWith<IllegalArgumentException> { GoalsConfig(tdeeMinBmrMultiplier = 3.0) }
        assertTrue(runCatching { GoalsConfig(trendAlpha = 1.0, previousTdeeWeight = 0.0) }.isSuccess)
    }

    @Test
    fun daysToGoal() {
        // 80 -> 75 at -0.5 kg/wk = 10 weeks = 70 days
        assertEquals(70, PlanCalculator.daysToGoal(80.0, 75.0, -0.5))
        // 70 -> 71 at +0.3 kg/wk = 3.33 weeks = 23.33 -> 24 days
        assertEquals(24, PlanCalculator.daysToGoal(70.0, 71.0, 0.3))
        assertEquals(0, PlanCalculator.daysToGoal(70.0, 70.0, 0.3))
        assertNull(PlanCalculator.daysToGoal(80.0, 75.0, 0.5))
        assertNull(PlanCalculator.daysToGoal(80.0, 75.0, 0.0))
        assertNull(PlanCalculator.daysToGoal(Double.NaN, 75.0, -0.5))
    }

    @Test
    fun rawBetweenUnroundedAndRoundedFloorRoundsUpWithoutWarning() {
        // female light, r = -0.45 -> delta -495 -> raw 1829.09375 - 495 = 1334.09 (>= BMR 1330.25, < 1340)
        val plan = plan(female, ActivityLevel.LIGHT, -0.45)
        assertEquals(1340, plan.kcalTarget)
        assertTrue(plan.warnings.none { it is PlanWarning.BelowFloor })
        // exactly on the boundary: raw 1335 vs BMR 1330.25 -> 1340, no warning
        val cfg = GoalsConfig()
        assertEquals(TargetDecision(1340, emptyList()), decideTarget(1335.0, Sex.FEMALE, 1330.25, false, cfg))
        // raw 1330 is below the unrounded floor 1330.25 -> warning
        assertEquals(
            TargetDecision(1340, listOf(PlanWarning.BelowFloor(1330, 1340, clamped = true))),
            decideTarget(1330.0, Sex.FEMALE, 1330.25, false, cfg),
        )
    }

    @Test
    fun hardMinimumAppliesInInitialPlanEvenWhenAllowed() {
        // 30 kg, 120 cm, 50y female: BMR = 300 + 750 - 250 - 161 = 639; sedentary TDEE = 766.8; r = 0 -> raw 767
        val tiny = BodyProfile(Sex.FEMALE, ageYears = 50, heightCm = 120.0, weightKg = 30.0)
        val allowed = plan(tiny, ActivityLevel.SEDENTARY, 0.0, allowBelowFloor = true)
        assertEquals(1000, allowed.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(767, 1200, clamped = false) in allowed.warnings)
        assertTrue(PlanWarning.BelowHardMinimum(767, 1000) in allowed.warnings)
        // without the override the normal floor (1200) applies and the hard minimum is irrelevant
        val normal = plan(tiny, ActivityLevel.SEDENTARY, 0.0)
        assertEquals(1200, normal.kcalTarget)
        assertTrue(normal.warnings.none { it is PlanWarning.BelowHardMinimum })
    }
}

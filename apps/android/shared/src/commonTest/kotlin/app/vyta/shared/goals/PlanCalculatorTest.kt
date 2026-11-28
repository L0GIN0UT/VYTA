package app.vyta.shared.goals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanCalculatorTest {
    private val male = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 80.0)
    private val female = BodyProfile(Sex.FEMALE, ageYears = 28, heightCm = 165.0, weightKg = 60.0)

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
    fun maleCutPlanWithMacroSplit() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, -0.5)
        // target = 2759 - 550 = 2209
        // protein = 1.8*80 = 144 g (576 kcal); fat = 0.8*80 = 64 g (576 kcal)
        // carbs = (2209 - 576 - 576) / 4 = 1057 / 4 = 264.25 -> 264 g
        assertEquals(GoalType.CUT, plan.goalType)
        assertEquals(1780.0, plan.bmr, 1e-9)
        assertEquals(2759.0, plan.tdee, 1e-9)
        assertEquals(-550.0, plan.dailyDeltaKcal, 1e-9)
        assertEquals(2209, plan.kcalTarget)
        assertEquals(144, plan.proteinG)
        assertEquals(64, plan.fatG)
        assertEquals(264, plan.carbG)
        assertTrue(plan.warnings.isEmpty())
    }

    @Test
    fun femaleMaintenancePlan() {
        val plan = PlanCalculator.initialPlan(female, ActivityLevel.LIGHT, 0.0)
        // target = round(1829.09375) = 1829
        // protein = 108 g (432 kcal); fat = 48 g (432 kcal); carbs = (1829 - 864) / 4 = 241.25 -> 241
        assertEquals(GoalType.MAINTAIN, plan.goalType)
        assertEquals(1829, plan.kcalTarget)
        assertEquals(108, plan.proteinG)
        assertEquals(48, plan.fatG)
        assertEquals(241, plan.carbG)
        assertTrue(plan.warnings.isEmpty())
    }

    @Test
    fun customMacros() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, 0.0, MacroSettings(2.0, 1.0))
        // target 2759; protein 160 g (640); fat 80 g (720); carbs = (2759 - 1360) / 4 = 349.75 -> 350
        assertEquals(160, plan.proteinG)
        assertEquals(80, plan.fatG)
        assertEquals(350, plan.carbG)
    }

    @Test
    fun macroSettingsValidated() {
        assertTrue(runCatching { MacroSettings(proteinGPerKg = 1.1) }.isFailure)
        assertTrue(runCatching { MacroSettings(proteinGPerKg = 2.5) }.isFailure)
        assertTrue(runCatching { MacroSettings(fatGPerKg = 0.5) }.isFailure)
        assertTrue(runCatching { MacroSettings(1.2, 0.6) }.isSuccess)
    }

    @Test
    fun maleBelowBmrFloorIsClamped() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, -1.0)
        // -1.0 kg/wk -> delta -1100 -> 2759 - 1100 = 1659 < floor max(1780, 1500) = 1780
        assertEquals(1780, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(requestedKcal = 1659, floorKcal = 1780, clamped = true) in plan.warnings)
        // 1.0/80 = 1.25 %/wk > 1 % -> also aggressive
        assertTrue(plan.warnings.any { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun femaleFloorIsBmrRoundedUp() {
        val plan = PlanCalculator.initialPlan(female, ActivityLevel.LIGHT, -0.5)
        // 1829.09375 - 550 = 1279.09 -> 1279 < floor max(1330.25, 1200) -> ceil = 1331
        assertEquals(1331, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1279, 1331, clamped = true) in plan.warnings)
    }

    @Test
    fun maleAbsoluteFloor1500AppliesWhenBmrIsLower() {
        val older = BodyProfile(Sex.MALE, ageYears = 60, heightCm = 160.0, weightKg = 60.0)
        // BMR = 600 + 1000 - 300 + 5 = 1305; TDEE = 1305 * 1.2 = 1566; cut -0.25 -> -275 -> 1291
        // floor = max(1305, 1500) = 1500
        val plan = PlanCalculator.initialPlan(older, ActivityLevel.SEDENTARY, -0.25)
        assertEquals(1500, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1291, 1500, clamped = true) in plan.warnings)
    }

    @Test
    fun allowBelowFloorKeepsTargetButWarns() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, -1.0, allowBelowFloor = true)
        assertEquals(1659, plan.kcalTarget)
        assertTrue(PlanWarning.BelowFloor(1659, 1780, clamped = false) in plan.warnings)
    }

    @Test
    fun cutAboveOnePercentIsAggressive() {
        // 80 kg: limit 0.8 kg/wk. -0.9 kg/wk = 1.125 %/wk
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.VERY_HIGH, -0.9)
        val warning = plan.warnings.filterIsInstance<PlanWarning.RateTooAggressive>().single()
        assertEquals(1.125, warning.ratePercentPerWeek, 1e-9)
        assertEquals(1.0, warning.limitPercentPerWeek, 1e-9)
    }

    @Test
    fun cutExactlyAtLimitIsNotAggressive() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.VERY_HIGH, -0.8)
        assertTrue(plan.warnings.none { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun bulkAboveHalfPercentIsAggressive() {
        // 80 kg: limit 0.4 kg/wk. +0.5 kg/wk = 0.625 %/wk
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, 0.5)
        val warning = plan.warnings.filterIsInstance<PlanWarning.RateTooAggressive>().single()
        assertEquals(0.625, warning.ratePercentPerWeek, 1e-9)
        assertEquals(0.5, warning.limitPercentPerWeek, 1e-9)
        // target = 2759 + 550 = 3309
        assertEquals(3309, plan.kcalTarget)
    }

    @Test
    fun bulkAtLimitIsNotAggressive() {
        val plan = PlanCalculator.initialPlan(male, ActivityLevel.MODERATE, 0.4)
        assertTrue(plan.warnings.none { it is PlanWarning.RateTooAggressive })
    }

    @Test
    fun carbsNegativeWhenMacrosExceedCalories() {
        val heavy = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 120.0)
        // BMR = 1200 + 1125 - 150 + 5 = 2180; TDEE = 2180 * 1.2 = 2616; cut -1.0 -> 1516
        // protein 2.4*120 = 288 g (1152); fat 0.8*120 = 96 g (864) -> 2016 kcal
        // carbs = (1516 - 2016) / 4 = -125 -> shortfall 500 kcal, carbs 0
        val macros = MacroSettings(proteinGPerKg = 2.4)
        val plan = PlanCalculator.initialPlan(heavy, ActivityLevel.SEDENTARY, -1.0, macros, allowBelowFloor = true)
        assertEquals(1516, plan.kcalTarget)
        assertEquals(0, plan.carbG)
        assertTrue(PlanWarning.CarbsNegative(500) in plan.warnings)
    }

    @Test
    fun floorClampAvoidsNegativeCarbs() {
        val heavy = BodyProfile(Sex.MALE, ageYears = 30, heightCm = 180.0, weightKg = 120.0)
        // clamped to floor 2180 -> carbs = (2180 - 2016) / 4 = 41
        val plan = PlanCalculator.initialPlan(heavy, ActivityLevel.SEDENTARY, -1.0, MacroSettings(2.4))
        assertEquals(2180, plan.kcalTarget)
        assertEquals(41, plan.carbG)
        assertTrue(plan.warnings.none { it is PlanWarning.CarbsNegative })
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
    }
}

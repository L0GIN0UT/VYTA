@file:Suppress("MagicNumber")

package app.vyta.shared.goals

import app.vyta.shared.sync.PulledRowValidator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoalsSyncValidationTest {
    private val profile = ProfilePayload("female", 30, "2026-03-10", 168.0, 62.0, "light", 5)
    private val plan =
        GoalPlanPayload(
            "p1",
            "2026-03-10",
            "cut",
            -0.5,
            -0.5,
            1.8,
            0.8,
            1500.0,
            2000.0,
            1700,
            112,
            50,
            200,
            false,
            55.0,
            1,
            2,
        )

    @Test
    fun validRowsPass() {
        assertTrue(PulledRowValidator.profile(profile))
        assertTrue(PulledRowValidator.goalPlan(plan))
        assertTrue(
            PulledRowValidator.goalPlan(plan.copy(goalType = "maintain", rateKgWeek = 0.0, targetWeightKg = null)),
        )
    }

    @Test
    fun profileBoundsAreEnforced() {
        val bad =
            listOf(
                profile.copy(sex = "other"),
                profile.copy(ageYears = 17),
                profile.copy(ageYears = 101),
                profile.copy(ageRecordedOn = "2026-13-40"),
                profile.copy(ageRecordedOn = "10.03.2026"),
                profile.copy(heightCm = 119.9),
                profile.copy(heightCm = Double.NaN),
                profile.copy(weightKg = 300.1),
                profile.copy(weightKg = Double.POSITIVE_INFINITY),
                profile.copy(activity = "extreme"),
            )
        bad.forEach { assertFalse(PulledRowValidator.profile(it), "should be rejected: $it") }
    }

    @Test
    fun planBoundsAreEnforced() {
        val bad =
            listOf(
                plan.copy(id = ""),
                plan.copy(validFrom = "2026-02-30"),
                plan.copy(goalType = "bulk"),
                plan.copy(rateKgWeek = -1.6),
                plan.copy(rateKgWeek = 1.1, goalType = "gain"),
                plan.copy(goalType = "gain"),
                plan.copy(goalType = "maintain"),
                plan.copy(effectiveRateKgWeek = 3.1),
                plan.copy(effectiveRateKgWeek = Double.NaN),
                plan.copy(proteinGKg = 0.0),
                plan.copy(fatGKg = 5.1),
                plan.copy(bmr = 5000.1),
                plan.copy(tdee = 0.0),
                plan.copy(kcalTarget = 999),
                plan.copy(kcalTarget = 10_001),
                plan.copy(proteinG = -1),
                plan.copy(carbG = 2001),
                plan.copy(targetWeightKg = 29.9),
                plan.copy(goalType = "maintain", rateKgWeek = 0.0),
                plan.copy(updatedAt = 0),
            )
        bad.forEach { assertFalse(PulledRowValidator.goalPlan(it), "should be rejected: $it") }
    }

    @Test
    fun theCapsAreInclusive() {
        assertTrue(PulledRowValidator.profile(profile.copy(ageYears = 18, heightCm = 120.0, weightKg = 300.0)))
        assertTrue(
            PulledRowValidator.goalPlan(
                plan.copy(rateKgWeek = -1.5, kcalTarget = 10_000, tdee = 10_000.0, bmr = 5000.0, proteinG = 2000),
            ),
        )
    }

    @Test
    fun theWireNamesAreSnakeCase() {
        val json =
            app.vyta.shared.db.VytaJson
                .encodeToString(GoalPlanPayload.serializer(), plan)
        assertEquals(true, "\"protein_g_kg\":1.8" in json && "\"effective_rate_kg_week\":-0.5" in json)
    }
}

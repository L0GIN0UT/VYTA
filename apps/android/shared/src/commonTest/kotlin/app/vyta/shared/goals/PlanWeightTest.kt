package app.vyta.shared.goals

import app.vyta.shared.presentation.aPlan
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlanWeightTest {
    private val profile = UserProfile(Sex.MALE, 30, LocalDate(2026, 1, 1), 180.0, 80.5, ActivityLevel.LIGHT, 1L)

    @Test
    fun theWeightIsDatedByThePlanInForceNotByTheAgeDateOfTheProfile() {
        val plan = aPlan().copy(validFrom = LocalDate(2026, 11, 24))

        assertEquals(PlanWeight(80.5, LocalDate(2026, 11, 24)), planWeightOf(profile, plan))
    }

    @Test
    fun aPlanRestoredByAnUndoKeepsTheDateOfThePlanItCopies() {
        val original = aPlan().copy(validFrom = LocalDate(2026, 11, 24))
        val accepted = original.copy(validFrom = LocalDate(2026, 12, 1), kcalTarget = original.kcalTarget - 150)
        // The undo saved the old values back under today's date: same calculation, so the same weight.
        val restored = original.copy(validFrom = LocalDate(2026, 12, 1))

        assertEquals(
            LocalDate(2026, 11, 24),
            planWeightOf(profile, restored, listOf(original, restored))?.recordedOn,
        )
        assertEquals(
            LocalDate(2026, 12, 1),
            planWeightOf(profile, accepted, listOf(original, accepted))?.recordedOn,
        )
    }

    @Test
    fun withoutAProfileOrAPlanThereIsNoWeightToShow() {
        assertNull(planWeightOf(null, aPlan()))
        assertNull(planWeightOf(profile, null))
    }
}

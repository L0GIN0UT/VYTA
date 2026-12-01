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
    fun withoutAProfileOrAPlanThereIsNoWeightToShow() {
        assertNull(planWeightOf(null, aPlan()))
        assertNull(planWeightOf(profile, null))
    }
}

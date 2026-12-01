@file:Suppress("MagicNumber") // sample data of previews and tests is literal by nature

package app.vyta.ui.progress

import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.presentation.progress.NormCardUi
import app.vyta.shared.weight.BelowFloorOption
import app.vyta.shared.weight.NormReason
import app.vyta.shared.weight.NormSuggestion
import kotlinx.datetime.LocalDate

/** The cards of the board "V9_NormCard" as data, for previews and tests. */
internal object NormSamples {
    private val today = LocalDate(2026, 12, 1)

    fun suggestion(
        previous: Int = 2_200,
        proposed: Int = 2_050,
        reasons: List<NormReason> = listOf(NormReason.WEEKLY_CHANGE_LIMITED),
        warnings: List<PlanWarning> = emptyList(),
        belowFloor: BelowFloorOption? = null,
    ) = NormSuggestion(
        basedOnPlanId = "plan-1",
        basedOnPlanUpdatedAt = 1L,
        basedOnProfileUpdatedAt = 1L,
        effectiveFrom = today,
        previousKcal = previous,
        proposedKcal = proposed,
        proteinG = 145,
        fatG = 64,
        carbG = 224,
        tdeeNew = 2_600.0,
        tdeeObserved = 2_190.0,
        bmr = 1_774.0,
        trendWeightKg = 80.4,
        windowStart = LocalDate(2026, 11, 17),
        windowEnd = LocalDate(2026, 11, 30),
        reasons = reasons,
        warnings = warnings,
        requiresConfirmation = false,
        avgIntakeKcal = 2_310.0,
        trendStartKg = 80.2,
        trendEndKg = 80.4,
        completeDays = 12,
        weighInsInWindow = 7,
        calculatedKcal = 2_050,
        dailyDeltaKcal = -550.0,
        floorKcal = 1_500,
        trendSpanDays = 13,
        tdeePrevious = 2_750.0,
        tdeeSmoothed = 2_583.0,
        rateKgPerWeek = -0.5,
        belowFloor = belowFloor,
    )

    fun down(eaten: Int? = 420) = NormCardUi.Proposal(suggestion(), eaten)

    fun up() =
        NormCardUi.Proposal(
            suggestion(previous = 2_200, proposed = 2_300, reasons = emptyList()),
            eatenTodayKcal = 420,
        )

    fun floor() =
        NormCardUi.Proposal(
            suggestion(
                previous = 1_600,
                proposed = 1_500,
                reasons = listOf(NormReason.CALORIE_FLOOR),
                belowFloor = BelowFloorOption(1_420, 1_500, 145, 64, 86),
            ),
            eatenTodayKcal = 420,
        )

    fun floorHold() =
        NormCardUi.Proposal(
            suggestion(
                previous = 1_500,
                proposed = 1_500,
                reasons = listOf(NormReason.CALORIE_FLOOR),
                belowFloor = BelowFloorOption(1_420, 1_500, 145, 64, 66),
            ),
            eatenTodayKcal = 420,
        )

    fun aggressive() =
        NormCardUi.Proposal(
            suggestion(
                previous = 2_400,
                proposed = 2_250,
                warnings = listOf(PlanWarning.RateTooAggressive(1.6, 1.0)),
            ),
            eatenTodayKcal = 420,
        )

    val fewWeighIns = NormCardUi.Insufficient(InsufficientReason.TooFewWeighIns(2, 4), windowDays = 14)
    val fewDays = NormCardUi.Insufficient(InsufficientReason.TooFewCompleteDays(7, 10), windowDays = 14)
    val nextCheck = NormCardUi.NextCheck(LocalDate(2026, 12, 8))
    val fine = NormCardUi.Fine(2_200, today, LocalDate(2026, 12, 8))
}

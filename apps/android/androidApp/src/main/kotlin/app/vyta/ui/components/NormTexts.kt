@file:Suppress("TooManyFunctions") // small text helpers of the norm card and its sheets, kept together

package app.vyta.ui.components

import android.content.res.Resources
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.PlanWarning
import app.vyta.shared.weight.NormReason
import app.vyta.shared.weight.NormSuggestion
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.progress.signedKcal
import app.vyta.ui.progress.signedWeight
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.roundToInt

private fun kcal(value: Int): String = NumberFormat.integer(value)

/** The proposal moves the norm by this much, in kcal (negative = lower). */
internal fun NormSuggestion.deltaKcal(): Int = proposedKcal - previousKcal

/** The floor-hold card: the data calls for less than the floor, and the norm already sits on the floor. */
internal fun NormSuggestion.isFloorHold(): Boolean = belowFloor != null && proposedKcal == previousKcal

/** "−150 ккал — меняем плавно": why the proposal is what it is, in one calm line. */
internal fun Resources.normReason(s: NormSuggestion): String {
    val floor = s.belowFloor
    val delta = signedKcal(s.deltaKcal())
    return when {
        floor != null && s.isFloorHold() -> {
            getString(R.string.norm_reason_floor_hold, kcal(floor.floorKcal))
        }

        floor != null -> {
            getString(R.string.norm_reason_floor, kcal(floor.kcal), kcal(floor.floorKcal))
        }

        NormReason.WEEKLY_CHANGE_LIMITED in s.reasons -> {
            getString(R.string.norm_reason_limited, delta)
        }

        NormReason.BMR_RANGE_LIMITED in s.reasons || NormReason.BMR_BOUND_OVERRODE_WEEKLY_LIMIT in s.reasons -> {
            getString(R.string.norm_reason_bmr, delta)
        }

        s.deltaKcal() > 0 -> {
            getString(R.string.norm_reason_up, delta)
        }

        else -> {
            getString(R.string.norm_reason_down, delta)
        }
    }
}

internal fun Resources.normMacros(s: NormSuggestion): String =
    getString(R.string.norm_macros, s.proteinG, s.fatG, s.carbG)

/** The days a proposal looked at, e.g. "14 дней": window start and end are both counted. */
internal fun NormSuggestion.windowDays(): Int = windowStart.daysUntil(windowEnd) + 1

/** "За 14 дней: в среднем 2 310 ккал, вес по тренду +0,2 кг → расход ≈ 2 190 ккал." plus the weekly-limit note. */
internal fun Resources.normWhy(s: NormSuggestion, weeklyLimitKcal: Int): String {
    val days = getQuantityString(R.plurals.progress_period_days, s.windowDays(), s.windowDays())
    val line =
        getString(
            R.string.norm_why,
            days,
            kcal(s.avgIntakeKcal.roundToInt()),
            signedWeight(s.trendEndKg - s.trendStartKg),
            kcal(s.tdeeObserved.roundToInt()),
        )
    return if (NormReason.WEEKLY_CHANGE_LIMITED in s.reasons) {
        getString(R.string.norm_why_limit, "$line.", weeklyLimitKcal)
    } else {
        line
    }
}

/** What a proposal asks the user to do about the pace: a calm link to the goal when it is fast. */
internal fun NormSuggestion.paceIsFast(): Boolean = warnings.any { it is PlanWarning.RateTooAggressive }

internal fun NormSuggestion.carbsAreTight(): Boolean = warnings.any { it is PlanWarning.CarbsNegative }

/** "Нужно 4 взвешивания за 2 недели — сейчас 2": the numbers of what is still missing, never a bare "not enough". */
internal fun Resources.insufficientTitle(reason: InsufficientReason): String =
    when (reason) {
        is InsufficientReason.TooFewWeighIns -> {
            getString(
                R.string.norm_need_weigh_ins,
                getQuantityString(R.plurals.norm_weigh_ins_required, reason.required, reason.required),
                reason.found,
            )
        }

        is InsufficientReason.TooFewCompleteDays -> {
            getQuantityString(R.plurals.norm_need_complete_days, reason.required, reason.required, reason.found)
        }

        is InsufficientReason.TrendWarmingUp -> {
            getQuantityString(
                R.plurals.norm_need_history_days,
                reason.requiredDays,
                reason.requiredDays,
                reason.availableDays,
            )
        }

        is InsufficientReason.WeighInSpanTooShort -> {
            getQuantityString(R.plurals.norm_need_span_days, reason.requiredDays, reason.requiredDays, reason.spanDays)
        }

        is InsufficientReason.WindowTooShort -> {
            getQuantityString(
                R.plurals.norm_need_window_days,
                reason.requiredDays,
                reason.requiredDays,
                reason.availableDays,
            )
        }
    }

/** "8 декабря" for the next check. */
internal fun Resources.nextCheckDate(date: LocalDate): String =
    getString(
        R.string.progress_day_month,
        date.day,
        getStringArray(R.array.progress_months_genitive)[date.month.ordinal],
    )

/** The kcal of the proposal as the buttons print it: "2 050". */
internal fun normKcalText(value: Int): String = kcal(value)

/** "80,2 → 80,4 кг": the trend over the window, as in the details sheet. */
internal fun NormSuggestion.trendRange(): Pair<String, String> = formatWeight(trendStartKg) to formatWeight(trendEndKg)

package app.vyta.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.presentation.onboarding.PaceTag
import kotlinx.datetime.LocalDate

/** Kilograms with one decimal ("78,4"). */
internal fun kgText(value: Double): String = NumberFormat.decimal(value, 1)

/** A pace in kg per week without a trailing zero ("0,5", "0,25"). */
internal fun paceText(value: Double): String = NumberFormat.decimal(value, 2).trimEnd('0').trimEnd(',')

@Composable
internal fun paceTagText(tag: PaceTag): String =
    stringResource(
        when (tag) {
            PaceTag.SOFT -> R.string.pace_soft
            PaceTag.USUAL -> R.string.pace_usual
            PaceTag.FAST -> R.string.pace_fast
        },
    )

@Composable
internal fun activityName(level: ActivityLevel): String =
    stringResource(
        when (level) {
            ActivityLevel.SEDENTARY -> R.string.activity_sedentary
            ActivityLevel.LIGHT -> R.string.activity_light
            ActivityLevel.MODERATE -> R.string.activity_moderate
            ActivityLevel.HIGH -> R.string.activity_high
            ActivityLevel.VERY_HIGH -> R.string.activity_very_high
        },
    )

@Composable
internal fun activityHint(level: ActivityLevel): String =
    stringResource(
        when (level) {
            ActivityLevel.SEDENTARY -> R.string.activity_sedentary_hint
            ActivityLevel.LIGHT -> R.string.activity_light_hint
            ActivityLevel.MODERATE -> R.string.activity_moderate_hint
            ActivityLevel.HIGH -> R.string.activity_high_hint
            ActivityLevel.VERY_HIGH -> R.string.activity_very_high_hint
        },
    )

/** "к 28 февраля", or "к февралю 2027" when the date is far enough that the year matters. */
@Composable
internal fun goalDateText(date: LocalDate, showYear: Boolean): String =
    if (showYear) {
        stringResource(
            R.string.date_month_year,
            stringArrayResource(R.array.months_dative)[date.month.ordinal],
            date.year,
        )
    } else {
        stringResource(
            R.string.date_day_month,
            date.day,
            stringArrayResource(R.array.months_genitive)[date.month.ordinal],
        )
    }

/** "29 ноября" for a plain day reference ("на 29 ноября"). */
@Composable
internal fun dayMonthText(date: LocalDate): String =
    "${date.day} ${stringArrayResource(R.array.months_genitive)[date.month.ordinal]}"

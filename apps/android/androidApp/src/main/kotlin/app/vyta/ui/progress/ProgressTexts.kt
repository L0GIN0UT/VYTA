@file:Suppress("TooManyFunctions") // small text helpers of the progress screen, kept together

package app.vyta.ui.progress

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.profile.formatWeight
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs
import kotlin.math.roundToLong

private const val MINUS = "\u2212"
private const val TENTHS_PER_KG = 10.0

/** "24 нояб", the short date of axes and tables. */
fun Resources.shortDate(date: LocalDate): String =
    getString(R.string.progress_day_month, date.day, getStringArray(R.array.progress_months_short)[date.month.ordinal])

/** "1 дек · вт", the date of a history or table row; the weekday is dropped when the font is large. */
fun Resources.rowDate(date: LocalDate, withWeekday: Boolean): String =
    if (withWeekday) {
        getString(
            R.string.progress_day_month_weekday,
            date.day,
            getStringArray(R.array.progress_months_short)[date.month.ordinal],
            getStringArray(R.array.progress_weekdays_short)[date.dayOfWeek.ordinal],
        )
    } else {
        shortDate(date)
    }

/** "25 ноября": the long date of the next check and the details sheet. */
fun Resources.longDate(date: LocalDate): String =
    getString(
        R.string.progress_day_month,
        date.day,
        getStringArray(R.array.progress_months_genitive)[date.month.ordinal],
    )

/** "Среда, 25 ноября", the fixed date of the sheet in edit mode. */
fun Resources.fullDay(date: LocalDate): String =
    getString(
        R.string.weigh_in_date_fixed,
        getStringArray(R.array.progress_weekdays_full)[date.dayOfWeek.ordinal],
        longDate(date),
    )

/** "сегодня", "вчера", "позавчера", "5 дней назад": how long ago [date] was. */
fun Resources.agoText(date: LocalDate, today: LocalDate): String {
    val days = date.daysUntil(today)
    return when {
        days <= 0 -> getString(R.string.progress_ago_today)
        days == 1 -> getString(R.string.progress_ago_yesterday)
        days == 2 -> getString(R.string.progress_ago_day_before)
        else -> getQuantityString(R.plurals.progress_ago_days, days, days)
    }
}

@Composable
fun rememberShortDate(date: LocalDate): String = LocalResources.current.shortDate(date)

/** "+0,2", "−1,5", "0": a change of weight in kg to one decimal, with a real minus sign. */
fun signedWeight(delta: Double): String {
    val tenths = (delta * TENTHS_PER_KG).roundToLong()
    return when {
        tenths > 0 -> "+" + formatWeight(abs(delta))
        tenths < 0 -> MINUS + formatWeight(abs(delta))
        else -> "0"
    }
}

/** "+150", "−150": a change of the norm in kcal, with a real minus sign. */
fun signedKcal(delta: Int): String =
    when {
        delta > 0 -> "+$delta"
        delta < 0 -> MINUS + abs(delta)
        else -> "0"
    }

/** "1 декабря, вторник": a date as it is said aloud. */
fun Resources.spokenDate(date: LocalDate): String =
    longDate(date) + ", " + getStringArray(R.array.progress_weekdays_full)[date.dayOfWeek.ordinal].lowercase()

/** "80,2 килограмма", "81 килограмм": the unit declines by the whole number, a fraction is always "килограмма". */
fun Resources.spokenKg(kg: Double): String {
    val tenths = (kg * TENTHS_PER_KG).roundToLong()
    val whole = tenths % TENTHS_PER_KG.toLong() == 0L
    val count = if (whole) (tenths / TENTHS_PER_KG.toLong()).toInt() else FRACTION_COUNT
    return getQuantityString(R.plurals.spoken_kilograms, count, formatWeight(kg))
}

/** Any count that selects the "few/other" form, which is what fractions use. */
private const val FRACTION_COUNT = 2

/** "1 декабря, вторник: 2 310 килокалорий, норма 2 200", or "день ещё идёт" for the unfinished one. */
fun Resources.intakeRowSpoken(
    date: String,
    kcal: Int,
    norm: Int?,
    inProgress: Boolean,
): String =
    if (inProgress) {
        getString(R.string.progress_table_intake_row_in_progress_spoken, date)
    } else {
        val eaten = getQuantityString(R.plurals.spoken_kcal, kcal, NumberFormat.integer(kcal))
        if (norm == null) {
            getString(R.string.progress_table_intake_row_spoken_no_norm, date, eaten)
        } else {
            getString(R.string.progress_table_intake_row_spoken, date, eaten, NumberFormat.integer(norm))
        }
    }

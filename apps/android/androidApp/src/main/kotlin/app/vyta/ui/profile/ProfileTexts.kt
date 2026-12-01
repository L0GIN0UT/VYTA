package app.vyta.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.GoalType
import app.vyta.shared.presentation.profile.LastSyncAge
import app.vyta.shared.presentation.profile.PlanSummary
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

/** "21 марта", or with the year when the date is far off ("21 марта 2027"). */
@Composable
fun formatDayMonth(date: LocalDate, withYear: Boolean): String {
    val month = stringArrayResource(R.array.profile_months_genitive)[date.monthNumber - 1]
    return if (withYear) {
        stringResource(R.string.profile_date_day_month_year, date.dayOfMonth, month, date.year)
    } else {
        stringResource(R.string.profile_date_day_month, date.dayOfMonth, month)
    }
}

/** "Сушка, −0,5 кг в неделю". */
@Composable
fun goalTitle(plan: PlanSummary): String {
    val rate = NumberFormat.decimal(abs(plan.rateKgPerWeek), 1)
    return when (plan.goalType) {
        GoalType.CUT -> stringResource(R.string.profile_goal_cut, rate)
        GoalType.GAIN -> stringResource(R.string.profile_goal_gain, rate)
        GoalType.MAINTAIN -> stringResource(R.string.profile_goal_maintain)
    }
}

@Composable
fun lastSyncText(age: LastSyncAge): String =
    when (age) {
        LastSyncAge.Never -> stringResource(R.string.sync_last_never)
        LastSyncAge.JustNow -> stringResource(R.string.sync_last_now)
        is LastSyncAge.Minutes -> pluralStringResource(R.plurals.sync_last_minutes, age.count, age.count)
        is LastSyncAge.Hours -> pluralStringResource(R.plurals.sync_last_hours, age.count, age.count)
        is LastSyncAge.Days -> pluralStringResource(R.plurals.sync_last_days, age.count, age.count)
    }

/** "78,4", and "72" for a whole number: a target set to 72 kg is not shown as "72,0". */
fun formatWeight(kg: Double): String {
    // Rounded to the shown tenth first, so 71.96 also reads "72" and never "72,0".
    val tenths = (kg * TENTHS_PER_KG).roundToLong()
    return if (tenths % TENTHS_PER_KG.toLong() == 0L) {
        NumberFormat.integer((tenths / TENTHS_PER_KG.toLong()).toInt())
    } else {
        NumberFormat.decimal(tenths / TENTHS_PER_KG, 1)
    }
}

private const val TENTHS_PER_KG = 10.0

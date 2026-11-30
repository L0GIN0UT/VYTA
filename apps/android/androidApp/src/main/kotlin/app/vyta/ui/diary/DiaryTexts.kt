@file:Suppress("TooManyFunctions") // small composables of one screen, kept together

package app.vyta.ui.diary

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import app.vyta.R
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.ItemQuantity
import app.vyta.shared.diary.MealView
import app.vyta.shared.food.PartialSum
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.diary.DiaryUiState
import app.vyta.ui.components.VytaMealLine
import app.vyta.ui.components.summarizeItems
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

// Russian text of the diary: typed state in, strings out. Dates, quantities and slot names are assembled here
// (declension and spacing are the platform's job, see ADR-0009).

private const val MINUTES_PER_HOUR = 60
private const val WHOLE_TOLERANCE = 0.05
private const val YESTERDAY_HINT_MAX_LENGTH = 38
private const val MILLILITRES_PER_LITRE = 1000.0

/** "Сегодня", "Вчера", "Завтра", otherwise the date ("28 ноября", with the year when it is not this year). */
@Composable
internal fun dayTitle(state: DiaryUiState): String =
    when (state.daysFromToday) {
        0 -> stringResource(R.string.diary_title_today)
        -1 -> stringResource(R.string.diary_title_yesterday)
        1 -> stringResource(R.string.diary_title_tomorrow)
        else -> dateText(state.date, state.today)
    }

/** "воскресенье, 29 ноября" for the three named days, the weekday alone for any other date. */
@Composable
internal fun daySubtitle(state: DiaryUiState): String {
    val weekday = stringArrayResource(R.array.diary_weekdays)[state.date.dayOfWeek.ordinal]
    return if (state.daysFromToday in -1..1) {
        stringResource(R.string.diary_date_with_weekday, weekday, dateText(state.date, state.today))
    } else {
        weekday
    }
}

@Composable
internal fun dateText(date: LocalDate, today: LocalDate): String = dateText(LocalResources.current, date, today)

/** The same text outside composition (snackbars); the year is only named when it is not the current one. */
internal fun dateText(
    resources: Resources,
    date: LocalDate,
    today: LocalDate,
): String {
    val month = resources.getStringArray(R.array.diary_months_genitive)[date.month.ordinal]
    return if (date.year == today.year) {
        resources.getString(R.string.diary_date_day_month, date.day, month)
    } else {
        resources.getString(R.string.diary_date_day_month_year, date.day, month, date.year)
    }
}

/** Fibre, sugar or salt over several foods: exact, "at least X" when some have no value, a dash when none has. */
@Composable
internal fun partialText(sum: PartialSum): String =
    when {
        sum.isComplete -> stringResource(R.string.diary_detail_grams, amountText(sum.sum))
        sum.known == 0 -> stringResource(R.string.diary_detail_unknown)
        else -> stringResource(R.string.diary_detail_at_least, amountText(sum.sum))
    }

/** Minutes since midnight as "8:40". */
internal fun clockText(minuteOfDay: Int): String =
    "${minuteOfDay / MINUTES_PER_HOUR}:${(minuteOfDay % MINUTES_PER_HOUR).toString().padStart(2, '0')}"

/** 250 -> "250", 0.5 -> "0,5": no trailing zeros, one decimal at most. */
internal fun amountText(value: Double): String =
    if (abs(value - value.roundToInt()) < WHOLE_TOLERANCE) {
        NumberFormat.integer(value.roundToInt())
    } else {
        NumberFormat.decimal(value, 1)
    }

/** "Овсянка 250 г", "Банан 1 шт". */
@Composable
internal fun itemText(item: DiaryItem): String {
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    return when (val quantity = item.quantity) {
        is ItemQuantity.Mass -> {
            stringResource(R.string.diary_item_grams, name, amountText(quantity.grams))
        }

        is ItemQuantity.Household -> {
            stringResource(R.string.diary_item_units, name, householdQuantityText(quantity.quantity, quantity.unitName))
        }
    }
}

/**
 * A counted portion without declining the unit's name (the name is the user's own word, "стаканчик", "упаковка"):
 * exactly one reads "1 стаканчик", anything else puts the count after a multiplication sign, "стаканчик × 2,5", which
 * is correct for every number in Russian.
 */
@Composable
internal fun householdQuantityText(quantity: Double, unitName: String): String =
    if (abs(quantity - 1.0) < WHOLE_TOLERANCE) {
        stringResource(R.string.diary_quantity_units, "1", unitName)
    } else {
        stringResource(R.string.diary_quantity_units_times, unitName, amountText(quantity))
    }

/** A line of a meal card: the name left, the quantity ("250 г", "1 шт") right. */
@Composable
internal fun itemLine(item: DiaryItem): VytaMealLine {
    val name = item.name ?: stringResource(R.string.diary_item_unknown)
    val quantity =
        when (val q = item.quantity) {
            is ItemQuantity.Mass -> {
                stringResource(R.string.diary_quantity_grams, amountText(q.grams))
            }

            is ItemQuantity.Household -> {
                householdQuantityText(q.quantity, q.unitName)
            }
        }
    return VytaMealLine(name, quantity)
}

@Composable
internal fun mealName(meal: MealView): String = meal.slotName ?: stringResource(R.string.diary_meal_generic)

/** "вчера: Творог 5% 200 г, яблоко", shortened at an item boundary; null when there is nothing to repeat. */
@Composable
internal fun yesterdayHint(meal: MealView): String? {
    if (meal.yesterday.isEmpty()) return null
    val labels = meal.yesterday.map { itemText(it) }
    val resources = LocalResources.current
    val moreOf: (Int) -> String = { count -> resources.getString(R.string.diary_meal_more, count) }
    return stringResource(R.string.diary_meal_yesterday, summarizeItems(labels, YESTERDAY_HINT_MAX_LENGTH, moreOf))
}

/** Litres with a decimal comma and no trailing zeros: 1200 ml -> "1,2", 250 ml -> "0,25", 2000 ml -> "2". */
internal fun litres(ml: Int): String =
    NumberFormat
        .decimal(
            ml / MILLILITRES_PER_LITRE,
            2,
        ).let { if (it.contains(',')) it.trimEnd('0').trimEnd(',') else it }

@Composable
internal fun failedText(count: Int): String = pluralStringResource(R.plurals.diary_banner_failed, count, count)

/** Spoken kcal of a meal for the card description: "420 килокалорий". */
@Composable
internal fun kcalSpoken(kcal: Int): String =
    pluralStringResource(R.plurals.spoken_kcal, kcal, NumberFormat.integer(kcal))

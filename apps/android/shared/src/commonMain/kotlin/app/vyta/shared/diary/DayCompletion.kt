package app.vyta.shared.diary

private const val MINUTES_PER_HOUR = 60

/**
 * When the diary offers "Закрыть день". Closing is the user's own "this day is complete" mark, which later feeds
 * the adaptive norm; it is never forced and never offered for a day with nothing logged.
 */
object DayCompletion {
    /** From this local time (the start of the dinner window, see [DefaultMealSlot.forMinuteOfDay]) today may be closed. */
    const val EVENING_FROM_MINUTE = 18 * MINUTES_PER_HOUR

    /**
     * Today: in the evening, or as soon as every shown meal has something logged ("after the last meal").
     * An open past day: always, if anything was logged. Tomorrow and closed days: never.
     */
    fun closeOffered(day: DiaryDayView, minuteOfDay: Int): Boolean =
        when {
            day.completed || !day.hasConfirmedEntries -> false
            day.isPast -> true
            day.isToday -> minuteOfDay >= EVENING_FROM_MINUTE || day.meals.all { it.items.isNotEmpty() }
            else -> false
        }

    /**
     * Grams of protein still missing, shown under the «Белки» bar. Only in the evening of today: earlier in the day
     * the number is just noise, there is plenty of time left to eat it.
     */
    fun proteinHint(day: DiaryDayView, minuteOfDay: Int): Int? =
        day.proteinLeftG?.takeIf {
            day.isToday && minuteOfDay >= EVENING_FROM_MINUTE && it >= DiaryDayView.MIN_PROTEIN_LEFT_G
        }
}

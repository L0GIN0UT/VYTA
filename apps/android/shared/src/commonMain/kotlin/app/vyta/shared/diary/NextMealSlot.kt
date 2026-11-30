package app.vyta.shared.diary

/** Which meal a food is logged into when the user did not choose one. */
object NextMealSlot {
    /** A meal whose usual time passed less than this long ago may still be the one being eaten. */
    private const val GRACE_MINUTES = 90

    /** A meal of a slot unknown on this phone has no usual time: it counts as the end of the day. */
    private const val UNKNOWN_MINUTE = 23 * 60

    /**
     * The next empty meal by time of day: the first shown, still-empty slot whose usual time is not clearly past;
     * if all of them are past, the latest empty one (closest to now). With nothing empty (or no slots) the plain
     * time-of-day rule [DefaultMealSlot.forMinuteOfDay] decides.
     */
    fun suggest(
        slots: List<MealSlot>,
        filledKeys: Set<String>,
        minuteOfDay: Int,
    ): String {
        val empty = slots.filter { !it.hidden && it.key !in filledKeys }
        val ahead = empty.filter { it.defaultMinute + GRACE_MINUTES >= minuteOfDay }.minByOrNull { it.defaultMinute }
        return (ahead ?: empty.maxByOrNull { it.defaultMinute })?.key ?: DefaultMealSlot.forMinuteOfDay(minuteOfDay)
    }

    /** The same rule over the meals the diary shows: a meal with nothing logged and no photo draft is empty. */
    fun forDay(day: DiaryDayView, minuteOfDay: Int): String {
        val slots =
            day.meals.mapIndexed { index, meal ->
                val minute = meal.usualMinute ?: UNKNOWN_MINUTE
                MealSlot(meal.slotKey, meal.slotName.orEmpty(), index, minute, hidden = false)
            }
        return suggest(slots, day.meals.filterNot { it.isEmpty }.mapTo(mutableSetOf()) { it.slotKey }, minuteOfDay)
    }
}

/**
 * The meals of the day that already hold something: confirmed entries or a photo draft (the status does not matter).
 * The one "meal is not empty" rule of the search and the diary (see [DiaryDayView.forDay] callers).
 */
fun DiaryDay.occupiedSlotKeys(): Set<String> = entries.mapTo(mutableSetOf()) { it.mealSlot }

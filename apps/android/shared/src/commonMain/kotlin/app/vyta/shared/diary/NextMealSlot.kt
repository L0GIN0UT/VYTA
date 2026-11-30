package app.vyta.shared.diary

/** Which meal a food is logged into when the user did not choose one. */
object NextMealSlot {
    /** A meal whose usual time passed less than this long ago may still be the one being eaten. */
    private const val GRACE_MINUTES = 90

    /**
     * The next empty meal by time of day: the first shown, still-empty slot whose usual time is not clearly past;
     * if all of them are past, the latest empty one (closest to now). With nothing empty (or no slots) the plain
     * time-of-day rule [DefaultMealSlot.forMinuteOfDay] decides.
     */
    fun suggest(slots: List<MealSlot>, filledKeys: Set<String>, minuteOfDay: Int): String {
        val empty = slots.filter { !it.hidden && it.key !in filledKeys }
        val ahead = empty.filter { it.defaultMinute + GRACE_MINUTES >= minuteOfDay }.minByOrNull { it.defaultMinute }
        return (ahead ?: empty.maxByOrNull { it.defaultMinute })?.key ?: DefaultMealSlot.forMinuteOfDay(minuteOfDay)
    }
}

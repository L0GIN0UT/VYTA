package app.vyta.shared.diary

import app.vyta.shared.common.AppClock
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.RecipeRepository
import app.vyta.shared.format.DayProgress
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.goals.SavedPlan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val MINUTES_PER_HOUR = 60

/** Atwater factor for protein, kcal per gram (same as GoalsConfig.kcalPerGramProtein). */
private const val KCAL_PER_G_PROTEIN = 4

/**
 * The day as the diary screen shows it: slots in order with their items, totals and plan progress, water and the
 * contextual extras. Re-emitted whenever the entries, water, slots or plan change. Names and units are looked up
 * when the day is built, so a later rename of a food shows up with the next change of the day.
 */
@Suppress("LongParameterList") // constructor-injected collaborators of one read model
class ObserveDiaryDay(
    private val diary: DiaryRepository,
    private val slots: MealSlotRepository,
    private val foods: FoodRepository,
    private val recipes: RecipeRepository,
    private val plans: ObservePlanFor,
    private val weekAverage: ComputeWeekAverage,
    private val clock: AppClock,
) {
    /** [today] is passed in (not read from the clock) so the caller's idea of "today" and the view always agree. */
    operator fun invoke(date: LocalDate, today: LocalDate): Flow<DiaryDayView> =
        combine(diary.observeDay(date), slots.observeSlots(), plans(date)) { day, slotList, plan ->
            Snapshot(day, slotList, plan)
        }.map { DayBuilder(it, today).build() }

    private class Snapshot(
        val day: DiaryDay,
        val slots: List<MealSlot>,
        val plan: SavedPlan?,
    )

    /** One build of one day: owns the lookup cache so each food is read once. */
    private inner class DayBuilder(
        private val snapshot: Snapshot,
        private val today: LocalDate,
    ) {
        private val day = snapshot.day
        private val isToday = day.date == today
        private val cache = mutableMapOf<String, String?>()

        suspend fun build(): DiaryDayView {
            val meals = meals()
            val eaten = MacroSums(day.totals.kcal, day.totals.protein, day.totals.fat, day.totals.carbs)
            val plan = snapshot.plan?.let { DayPlan(it.kcalTarget, it.proteinG, it.fatG, it.carbG) }
            val progress = DayProgress.of(plan?.kcal ?: 0, eaten.kcalRounded, meals.sumOf { it.draft?.kcal ?: 0 })
            return DiaryDayView(
                date = day.date,
                isToday = isToday,
                meals = meals,
                eaten = eaten,
                plan = plan,
                progress = progress,
                waterMl = day.waterMl,
                waterGoalMl = DiaryDayView.DEFAULT_WATER_GOAL_ML,
                weekAverage =
                    if (progress.isOverGoal ||
                        (day.date < today && day.completed)
                    ) {
                        weekAverage(day.date)
                    } else {
                        null
                    },
                proteinLeftG = proteinLeft(plan, eaten, progress),
                details = DetailSums(day.totals.fiber, day.totals.sugar, day.totals.salt),
                isPast = day.date < today,
                completed = day.completed,
            )
        }

        private fun proteinLeft(
            plan: DayPlan?,
            eaten: MacroSums,
            progress: DayProgress,
        ): Int? =
            if (plan == null || !isToday || eaten.kcal <= 0.0) {
                null
            } else {
                (plan.proteinG - eaten.proteinRounded).takeIf { it > 0 && fitsInRemainingKcal(it, progress) }
            }

        /** Hint only when that much protein still fits into the day's calories: never nudge past the plan. */
        private fun fitsInRemainingKcal(proteinG: Int, progress: DayProgress): Boolean =
            !progress.isOverGoal && proteinG * KCAL_PER_G_PROTEIN <= progress.remainingKcal

        private suspend fun meals(): List<MealView> {
            val bySlot = day.entries.groupBy { it.mealSlot }
            val yesterday = if (isToday) yesterdayBySlot() else emptyMap()
            val known = snapshot.slots.map { it.key }.toSet()
            val shown = snapshot.slots.filter { !it.hidden || it.key in bySlot }
            val ofKnownSlots = shown.map { meal(it.key, it, bySlot[it.key].orEmpty(), yesterday[it.key].orEmpty()) }
            // A slot pulled from another device may arrive after its entries: show them rather than lose them.
            val ofUnknownSlots =
                bySlot.keys.filter { it !in known }.map { meal(it, null, bySlot.getValue(it), emptyList()) }
            return ofKnownSlots + ofUnknownSlots
        }

        private suspend fun yesterdayBySlot(): Map<String, List<DiaryItem>> =
            diary
                .entries(day.date.minus(1, DateTimeUnit.DAY))
                .filter { it.status == EntryStatus.CONFIRMED }
                .groupBy { it.mealSlot }
                .mapValues { (_, entries) -> entries.map { item(it) } }

        private suspend fun meal(
            key: String,
            slot: MealSlot?,
            entries: List<DiaryEntry>,
            yesterday: List<DiaryItem>,
        ): MealView {
            val confirmed = entries.filter { it.status == EntryStatus.CONFIRMED }
            return MealView(
                slotKey = key,
                slotName = slot?.name,
                usualMinute = slot?.defaultMinute,
                firstMinute = firstMinute(confirmed),
                items = confirmed.map { item(it) },
                draft = draft(entries.filter { it.status != EntryStatus.CONFIRMED }),
                yesterday = if (entries.isEmpty()) yesterday else emptyList(),
            )
        }

        private suspend fun draft(entries: List<DiaryEntry>): DraftView? {
            if (entries.isEmpty()) return null
            val items = entries.map { item(it) }
            val recognizing = entries.any { it.status == EntryStatus.RECOGNIZING }
            return DraftView(
                phase = if (recognizing) DraftPhase.RECOGNIZING else DraftPhase.READY,
                kcal = MacroSums.of(items).kcalRounded,
                items = items,
            )
        }

        private fun firstMinute(entries: List<DiaryEntry>): Int? {
            val zone = clock.timeZone()
            return entries
                .map { Instant.fromEpochMilliseconds(it.createdAt).toLocalDateTime(zone) }
                .filter { it.date == day.date }
                .minOrNull()
                ?.let { it.hour * MINUTES_PER_HOUR + it.minute }
        }

        private suspend fun item(entry: DiaryEntry): DiaryItem {
            val unit = entry.unitId?.let { foods.unit(it) }
            val quantity =
                if (unit == null) {
                    ItemQuantity.Mass(entry.grams)
                } else {
                    ItemQuantity.Household(unit.id, unit.name, entry.grams / unit.grams, unit.grams)
                }
            return DiaryItem(entry.id, nameOf(entry), quantity, entry.snapshot)
        }

        private suspend fun nameOf(entry: DiaryEntry): String? {
            val foodId = entry.foodId
            val recipeId = entry.recipeId
            return when {
                foodId != null -> cache.getOrPut("f:$foodId") { foods.get(foodId)?.name }
                recipeId != null -> cache.getOrPut("r:$recipeId") { recipes.get(recipeId)?.name }
                else -> null
            }
        }
    }
}

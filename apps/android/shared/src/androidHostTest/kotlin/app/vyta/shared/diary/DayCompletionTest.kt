package app.vyta.shared.diary

import app.vyta.shared.food.Nutrients
import app.vyta.shared.format.DayProgress
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MORNING = 9 * 60
private const val EVENING = 19 * 60
private const val PLAN = 2150

class DayCompletionTest {
    private fun item(kcal: Double) =
        DiaryItem("i$kcal", "Еда", ItemQuantity.Mass(100.0), Nutrients(kcal, 0.0, 0.0, 0.0))

    private fun meal(key: String, vararg kcal: Double) =
        MealView(key, key, null, null, kcal.map(::item), draft = null, yesterday = emptyList())

    private fun day(
        meals: List<MealView>,
        isToday: Boolean = true,
        isPast: Boolean = false,
        completed: Boolean = false,
    ): DiaryDayView {
        val eaten = MacroSums.of(meals.flatMap { it.items })
        return DiaryDayView(
            date = LocalDate(2026, 11, 29),
            isToday = isToday,
            meals = meals,
            eaten = eaten,
            plan = DayPlan(PLAN, 141, 63, 255),
            progress = DayProgress.of(PLAN, eaten.kcalRounded, 0),
            waterMl = 0,
            waterGoalMl = 2000,
            weekAverage = null,
            proteinLeftG = null,
            isPast = isPast,
            completed = completed,
        )
    }

    private val allFilled = listOf(meal("b", 400.0), meal("l", 500.0), meal("d", 700.0), meal("s", 300.0))
    private val partial = listOf(meal("b", 400.0), meal("l"), meal("d"), meal("s"))

    @Test
    fun theMenuOffersClosingAnyDayWithAConfirmedEntryEvenInTheMorning() {
        assertTrue(DayCompletion.menuToggleOffered(day(partial)))
        assertTrue(DayCompletion.menuToggleOffered(day(partial, isToday = false, isPast = true)))
    }

    @Test
    fun theMenuNeverOffersClosingTomorrow() {
        assertFalse(DayCompletion.menuToggleOffered(day(partial, isToday = false, isPast = false)))
    }

    @Test
    fun theMenuNeverOffersClosingAnEmptyDayButAlwaysReopeningAClosedOne() {
        val empty = listOf(meal("b"), meal("l"))
        assertFalse(DayCompletion.menuToggleOffered(day(empty)))
        assertTrue(DayCompletion.menuToggleOffered(day(empty, completed = true)))
    }

    @Test
    fun todayIsNotOfferedInTheMorningOrMidday() {
        assertFalse(DayCompletion.closeOffered(day(partial), MORNING))
    }

    @Test
    fun todayIsOfferedInTheEveningOnceSomethingIsLogged() {
        assertTrue(DayCompletion.closeOffered(day(partial), EVENING))
    }

    @Test
    fun todayIsOfferedAfterTheLastMealEvenBeforeTheEvening() {
        assertTrue(DayCompletion.closeOffered(day(allFilled), MORNING))
    }

    @Test
    fun anEmptyDayIsNeverOffered() {
        val empty = listOf(meal("b"), meal("l"))
        assertFalse(DayCompletion.closeOffered(day(empty), EVENING))
        assertFalse(DayCompletion.closeOffered(day(empty, isToday = false, isPast = true), EVENING))
    }

    @Test
    fun anOpenPastDayWithEntriesIsOfferedAtAnyTime() {
        assertTrue(DayCompletion.closeOffered(day(partial, isToday = false, isPast = true), MORNING))
    }

    @Test
    fun aClosedDayIsNotOfferedAgain() {
        assertFalse(DayCompletion.closeOffered(day(allFilled, completed = true), EVENING))
    }

    @Test
    fun tomorrowIsNotOffered() {
        assertFalse(DayCompletion.closeOffered(day(allFilled, isToday = false, isPast = false), EVENING))
    }

    @Test
    fun proteinHintIsOnlyForTheEveningOfToday() {
        val withProtein = day(partial).copy(proteinLeftG = 40)
        assertTrue(DayCompletion.proteinHint(withProtein, EVENING) == 40)
        assertTrue(DayCompletion.proteinHint(withProtein, MORNING) == null)
        assertTrue(DayCompletion.proteinHint(withProtein.copy(isToday = false, isPast = true), EVENING) == null)
        assertTrue(DayCompletion.proteinHint(withProtein.copy(proteinLeftG = 10), EVENING) == null)
    }

    @Test
    fun aMealBeingRecognizedDoesNotCountAsLogged() {
        val draft = DraftView(DraftPhase.RECOGNIZING, 0, emptyList())
        val onlyDraft = listOf(MealView("l", "l", null, null, emptyList(), draft, emptyList()))
        assertFalse(DayCompletion.closeOffered(day(onlyDraft), EVENING))
    }
}

package app.vyta.shared.diary

import app.cash.turbine.test
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.UnitInput
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.Sex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR_MILLIS = 3_600_000L
private const val PLAN_KCAL = 2150
private const val EPS = 1e-9

class ObserveDiaryDayTest : DbTest() {
    private val observe
        get() =
            ObserveDiaryDay(
                diary = env.diary,
                slots = env.slots,
                foods = env.foods,
                recipes = env.recipes,
                plans = ObservePlanFor(env.profiles),
                weekAverage = ComputeWeekAverage(env.diary),
                clock = env.clock,
            )

    private suspend fun view(date: LocalDate = DAY, today: LocalDate = DAY) = observe(date, today).first()

    private suspend fun savePlan() {
        env
            .savePlan(PlanInput(Sex.MALE, 34, 180.0, 78.4, ActivityLevel.MODERATE, rateKgPerWeek = -0.5))
            .successOrFail()
    }

    private fun draftEntry(
        id: String,
        status: EntryStatus,
        kcal: Double?,
        slot: String = MealSlotKeys.LUNCH,
    ) = DiaryEntry(
        id = id,
        date = DAY,
        mealSlot = slot,
        foodId = null,
        recipeId = null,
        grams = 150.0,
        unitId = null,
        snapshot = kcal?.let { Nutrients(it, 0.0, 0.0, 0.0) },
        status = status,
        createdAt = env.clock.millis,
        updatedAt = env.clock.millis,
    )

    @Test
    fun listsTheVisibleSlotsInOrderWithNamesItemsAndPerSlotKcal() =
        runTest {
            val oats = food("Овсянка на молоке", Nutrients(98.0, 3.0, 2.0, 15.0))
            val banana = food("Банан", Nutrients(89.0, 1.0, 0.3, 23.0), listOf(UnitInput(name = "шт", grams = 120.0)))
            add(oats.id, 250.0)
            env.clock.millis += 1_000
            val unit = env.foods.units(banana.id).single()
            env
                .addEntry(
                    AddEntryRequest(
                        DAY,
                        MealSlotKeys.BREAKFAST,
                        EntryTarget.OfFood(banana.id),
                        Portion.OfUnit(unit.id, 1.0),
                    ),
                ).successOrFail()

            val day = view()

            assertEquals(listOf("breakfast", "lunch", "dinner", "snack"), day.meals.map { it.slotKey })
            assertEquals(listOf("Завтрак", "Обед", "Ужин", "Перекус"), day.meals.map { it.slotName })
            val breakfast = day.meals.first()
            assertEquals(listOf("Овсянка на молоке", "Банан"), breakfast.items.map { it.name })
            assertEquals(ItemQuantity.Mass(250.0), breakfast.items[0].quantity)
            assertEquals(ItemQuantity.Household(unit.id, "шт", 1.0, 120.0), breakfast.items[1].quantity)
            assertEquals(245 + 107, breakfast.kcal) // 98*2.5 = 245, 89*1.2 = 106.8
            assertTrue(day.meals.drop(1).all { it.isEmpty })
        }

    @Test
    fun aHiddenSlotShowsOnlyWhileItHoldsEntries() =
        runTest {
            val oats = food()
            env.slots.setHidden(MealSlotKeys.SNACK, true)
            assertEquals(listOf("breakfast", "lunch", "dinner"), view().meals.map { it.slotKey })

            add(oats.id, 100.0, slot = MealSlotKeys.SNACK)

            assertEquals(MealSlotKeys.SNACK, view().meals.last().slotKey)
        }

    @Test
    fun anEntryOfAnUnknownSlotIsStillShownRatherThanLost() =
        runTest {
            val entry = add(food().id, 100.0)
            env.diary.update(entry.copy(mealSlot = "pulled-slot", updatedAt = entry.updatedAt + 1))

            val last = view().meals.last()

            assertEquals("pulled-slot", last.slotKey)
            assertNull(last.slotName)
            assertEquals(1, last.items.size)
        }

    @Test
    fun totalsExcludeDraftsAndDraftsAreSummedSeparately() =
        runTest {
            savePlan()
            add(food(per100 = Nutrients(100.0, 10.0, 2.0, 12.0)).id, 420.0)
            env.diary.insert(listOf(draftEntry("d1", EntryStatus.DRAFT, 490.0)))

            val day = view()

            assertEquals(420, day.eaten.kcalRounded)
            assertEquals(420, day.progress.eatenKcal)
            assertEquals(490, day.progress.draftKcal)
            val draft = assertNotNull(day.meals.first { it.slotKey == MealSlotKeys.LUNCH }.draft)
            assertEquals(DraftPhase.READY, draft.phase)
            assertEquals(490, draft.kcal)
            assertTrue(day.recognizing.isEmpty())
        }

    @Test
    fun aRecognizingDraftMakesItsSlotPending() =
        runTest {
            env.diary.insert(listOf(draftEntry("d1", EntryStatus.RECOGNIZING, null)))

            val day = view()

            assertEquals(listOf(MealSlotKeys.LUNCH), day.recognizing.map { it.slotKey })
            assertEquals(
                DraftPhase.RECOGNIZING,
                day.meals
                    .first { it.slotKey == MealSlotKeys.LUNCH }
                    .draft
                    ?.phase,
            )
        }

    @Test
    fun theProgressUsesThePlanInForceOnThatDate() =
        runTest {
            savePlan()
            val day = view()

            assertEquals(PLAN_KCAL, day.plan?.kcal)
            assertEquals(PLAN_KCAL, day.progress.remainingKcal)
            assertEquals(141, day.plan?.proteinG)

            val beforeThePlan = view(DAY.minus(5, DateTimeUnit.DAY))
            assertNull(beforeThePlan.plan)
            assertEquals(false, beforeThePlan.progress.hasGoal)
        }

    @Test
    fun yesterdaysSlotIsOfferedOnlyInAnEmptySlotOfToday() =
        runTest {
            val curd = food("Творог 5%", Nutrients(121.0, 17.0, 5.0, 3.0))
            add(curd.id, 200.0, YESTERDAY, MealSlotKeys.DINNER)

            val today = view().meals.first { it.slotKey == MealSlotKeys.DINNER }
            assertEquals(listOf("Творог 5%"), today.yesterday.map { it.name })

            add(curd.id, 100.0, DAY, MealSlotKeys.DINNER)
            assertTrue(
                view()
                    .meals
                    .first { it.slotKey == MealSlotKeys.DINNER }
                    .yesterday
                    .isEmpty(),
            )

            val pastDay = view(date = YESTERDAY, today = DAY)
            assertTrue(pastDay.meals.all { it.yesterday.isEmpty() })
        }

    @Test
    fun theFirstTimeIsOnlyKnownForEntriesLoggedOnTheDayItself() =
        runTest {
            env.clock.millis += 8 * HOUR_MILLIS + 40 * 60_000L // 20:40 UTC on DAY
            val oats = food()
            add(oats.id, 100.0, DAY, MealSlotKeys.DINNER)
            add(oats.id, 100.0, YESTERDAY, MealSlotKeys.DINNER)

            assertEquals(20 * 60 + 40, view().meals.first { it.slotKey == MealSlotKeys.DINNER }.firstMinute)
            assertNull(view(YESTERDAY).meals.first { it.slotKey == MealSlotKeys.DINNER }.firstMinute)
        }

    @Test
    fun waterIsSummedAndTheGoalIsTheDefault() =
        runTest {
            env.diary.addWater(DAY, 250)
            env.diary.addWater(DAY, 250)

            val day = view()

            assertEquals(500, day.waterMl)
            assertEquals(DiaryDayView.DEFAULT_WATER_GOAL_ML, day.waterGoalMl)
        }

    @Test
    fun theWeekAverageIsOnlyComputedForADayOverThePlan() =
        runTest {
            savePlan()
            val kcalPerGram = food(per100 = Nutrients(100.0, 0.0, 0.0, 0.0))
            listOf(0 to 2380.0, 1 to 2000.0, 2 to 2100.0).forEach { (daysAgo, kcal) ->
                add(kcalPerGram.id, kcal, DAY.minus(daysAgo, DateTimeUnit.DAY))
            }

            val over = view()
            assertEquals(WeekAverage(2160, 3), over.weekAverage)

            val within = view(DAY.minus(1, DateTimeUnit.DAY), DAY)
            assertNull(within.weekAverage)
        }

    @Test
    fun theProteinHintNeedsAPlanAndSomethingEatenToday() =
        runTest {
            assertNull(view().proteinLeftG)
            savePlan()
            assertNull(view().proteinLeftG, "nothing eaten yet: no hint")

            add(food(per100 = Nutrients(100.0, 10.0, 2.0, 12.0)).id, 200.0) // 20 g protein

            assertEquals(141 - 20, view().proteinLeftG)
            assertNull(view(YESTERDAY, DAY).proteinLeftG, "the hint is for today only")
        }

    @Test
    fun theProteinHintIsHiddenWhenThatMuchProteinDoesNotFitTheRemainingCalories() =
        runTest {
            savePlan()
            // 2000 kcal without protein: 150 kcal left, 141 g of protein would need 564.
            add(food(per100 = Nutrients(100.0, 0.0, 0.0, 25.0)).id, 2000.0)

            assertNull(view().proteinLeftG)
        }

    @Test
    fun detailsAreLowerBoundsWhenAFoodHasNoValue() =
        runTest {
            val withFibre = food("С клетчаткой", Nutrients(100.0, 0.0, 0.0, 25.0, fiber = 5.0))
            val without = food("Без данных", Nutrients(100.0, 0.0, 0.0, 25.0))
            add(withFibre.id, 100.0)
            add(without.id, 100.0, slot = MealSlotKeys.LUNCH)

            val day = view()

            assertEquals(5.0, day.details.fiber.sum, EPS)
            assertEquals(1, day.details.fiber.unknown)
            assertEquals(
                5.0,
                day.meals
                    .first()
                    .details.fiber.exactOrNull,
            )
            assertNull(
                day.meals[1]
                    .details.fiber.exactOrNull,
            )
        }

    @Test
    fun theViewFollowsChangesOfTheDay() =
        runTest {
            observe(DAY, DAY).test {
                assertTrue(awaitItem().meals.all { it.isEmpty })

                add(food().id, 100.0)

                val updated = awaitItem()
                assertEquals(
                    1,
                    updated.meals
                        .first()
                        .items.size,
                )
                cancelAndIgnoreRemainingEvents()
            }
        }
}

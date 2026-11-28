@file:Suppress("MagicNumber", "LargeClass", "TooManyFunctions")

package app.vyta.shared.diary

import app.cash.turbine.test
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.food.Food
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.FoodUnit
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.RecipeInput
import app.vyta.shared.food.RecipeItemInput
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.SaveRecipe
import app.vyta.shared.food.ToggleFavorite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val EPS = 1e-9
private val DAY = LocalDate(2026, 3, 10)
private val YESTERDAY = LocalDate(2026, 3, 9)

private suspend fun <T> flowFirst(flow: Flow<T>): T = flow.first()

class DiaryLocalTest {
    private val env = TestEnv()
    private val addEntry = AddDiaryEntry(env.diary, env.foods, env.recipes, env.ids, env.clock)
    private val updateEntry = UpdateDiaryEntry(env.diary, env.foods, env.clock)
    private val copy = CopyDiaryEntries(env.diary, env.ids, env.clock)

    @AfterTest
    fun tearDown() = env.close()

    private suspend fun food(
        name: String = "Овсянка",
        per100: Nutrients = Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0),
        units: List<FoodUnit> = emptyList(),
    ): Food {
        val result =
            SaveManualFood(env.foods, env.ids, env.clock)(
                ManualFoodInput(
                    name = name,
                    per100 = per100,
                    units =
                        units.map {
                            app.vyta.shared.food
                                .UnitInput(it.id, it.name, it.grams)
                        },
                ),
            )
        return (result as DomainResult.Success).value
    }

    private suspend fun add(
        foodId: String,
        grams: Double,
        date: LocalDate = DAY,
        slot: String = MealSlotKeys.BREAKFAST,
    ): DiaryEntry =
        (
            addEntry(
                AddEntryRequest(date, slot, EntryTarget.OfFood(foodId), Portion.Grams(grams)),
            ) as DomainResult.Success
        ).value

    @Test
    fun addEntrySnapshotsNutrientsAndEnqueuesOpAtomically() =
        runTest {
            val oats = food()
            val before = env.outbox().size

            val entry = add(oats.id, 50.0)

            assertEquals(185.0, entry.snapshot?.kcal ?: -1.0, EPS)
            assertEquals(5.0, entry.snapshot?.fiber ?: -1.0, EPS)
            assertNull(entry.snapshot?.sugar)
            assertEquals(EntryStatus.CONFIRMED, entry.status)
            val ops = env.outbox().drop(before)
            assertEquals(1, ops.size)
            assertEquals("diary_entry", ops.single().entity)
            assertEquals(entry.id, ops.single().entity_id)
            assertEquals("upsert", ops.single().op_type)
            assertTrue(ops.single().payload.contains("\"nutrients_snapshot\""))
        }

    @Test
    fun failedWriteRollsBackDataAndOutbox() =
        runTest {
            val before = env.outbox().size
            val invalid =
                DiaryEntry(
                    id = env.ids.newId(),
                    date = DAY,
                    mealSlot = MealSlotKeys.LUNCH,
                    foodId = null,
                    recipeId = null,
                    grams = 100.0,
                    unitId = null,
                    snapshot = null,
                    status = EntryStatus.CONFIRMED, // violates the CHECK: confirmed needs a source and snapshot
                    createdAt = 1,
                    updatedAt = 1,
                )
            val good = invalid.copy(id = env.ids.newId(), status = EntryStatus.DRAFT)

            assertFailsWith<Exception> { env.diary.insert(listOf(good, invalid)) }

            assertEquals(before, env.outbox().size)
            assertTrue(env.diary.entries(DAY).isEmpty())
        }

    @Test
    fun catalogEditDoesNotChangePastSnapshot() =
        runTest {
            val oats = food()
            val entry = add(oats.id, 100.0)
            SaveManualFood(env.foods, env.ids, env.clock)(
                ManualFoodInput(id = oats.id, name = "Овсянка", per100 = Nutrients(1.0, 1.0, 1.0, 1.0)),
            )
            assertEquals(
                1.0,
                env.foods
                    .get(oats.id)
                    ?.per100
                    ?.kcal ?: -1.0,
                EPS,
            )
            assertEquals(
                370.0,
                env.diary
                    .get(entry.id)
                    ?.snapshot
                    ?.kcal ?: -1.0,
                EPS,
            )
        }

    @Test
    fun unitPortionConvertsToGramsAndRejectsForeignUnit() =
        runTest {
            val egg = food("Яйцо", Nutrients(157.0, 12.7, 11.5, 0.7), listOf(FoodUnit("", "", "шт", 55.0)))
            val other = food("Хлеб")
            val unit = env.foods.units(egg.id).single()

            val ok =
                addEntry(
                    AddEntryRequest(
                        DAY,
                        MealSlotKeys.BREAKFAST,
                        EntryTarget.OfFood(egg.id),
                        Portion.OfUnit(unit.id, 2.0),
                    ),
                )
            val entry = (ok as DomainResult.Success).value
            assertEquals(110.0, entry.grams, EPS)
            assertEquals(unit.id, entry.unitId)
            assertEquals(157.0 * 1.1, entry.snapshot?.kcal ?: -1.0, 1e-6)

            val foreign =
                addEntry(
                    AddEntryRequest(
                        DAY,
                        MealSlotKeys.BREAKFAST,
                        EntryTarget.OfFood(other.id),
                        Portion.OfUnit(unit.id, 1.0),
                    ),
                )
            assertTrue(foreign is DomainResult.Failure)
        }

    @Test
    fun invalidGramsAreRejected() =
        runTest {
            val oats = food()
            for (bad in listOf(0.0, -5.0, Double.NaN)) {
                val result =
                    addEntry(AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfFood(oats.id), Portion.Grams(bad)))
                assertEquals(DomainResult.Failure(DomainError.Invalid("grams")), result)
            }
        }

    @Test
    fun updateGramsRescalesSnapshotMovesMealAndEnqueuesOp() =
        runTest {
            val oats = food()
            val entry = add(oats.id, 100.0)
            val before = env.outbox().size
            env.clock.millis += 1000

            val result = updateEntry(entry.id, Portion.Grams(200.0), MealSlotKeys.DINNER)

            val updated = (result as DomainResult.Success).value
            assertEquals(740.0, updated.snapshot?.kcal ?: -1.0, EPS)
            assertEquals(MealSlotKeys.DINNER, env.diary.get(entry.id)?.mealSlot)
            assertEquals(env.clock.millis, updated.updatedAt)
            assertEquals(1, env.outbox().size - before)
        }

    @Test
    fun deleteIsTombstoneExcludedFromReadsAndTotals() =
        runTest {
            val oats = food()
            val keep = add(oats.id, 100.0)
            val gone = add(oats.id, 100.0)

            assertTrue(DeleteDiaryEntry(env.diary)(gone.id) is DomainResult.Success)

            assertNull(env.diary.get(gone.id))
            assertEquals(listOf(keep.id), env.diary.entries(DAY).map { it.id })
            val row =
                env.database.diaryQueries
                    .selectEntriesByDate(DAY.toString())
                    .executeAsList()
            assertEquals(1, row.size)
            assertNotEquals(null, env.deletedAt(gone.id))
            val op = env.outbox().last()
            assertEquals("delete", op.op_type)
            assertEquals(gone.id, op.entity_id)
            assertTrue(DeleteDiaryEntry(env.diary)(gone.id) is DomainResult.Failure)
        }

    @Test
    fun dayTotalsExcludeDraftsAndRecognizing() =
        runTest {
            val oats = food()
            add(oats.id, 100.0)
            val template = add(oats.id, 100.0)
            env.diary.insert(
                listOf(
                    template.copy(id = env.ids.newId(), status = EntryStatus.DRAFT),
                    template.copy(id = env.ids.newId(), status = EntryStatus.RECOGNIZING),
                ),
            )

            val day = flowFirst(env.diary.observeDay(DAY))

            assertEquals(4, day.entries.size)
            assertEquals(740.0, day.totals.nutrients.kcal, EPS)
            assertEquals(2, day.totals.confirmedCount)
        }

    @Test
    fun copyMealCreatesNewIdsAndOutboxOpsAndSkipsDrafts() =
        runTest {
            val oats = food()
            val a = add(oats.id, 100.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            val b = add(oats.id, 50.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 70.0, YESTERDAY, MealSlotKeys.LUNCH)
            env.diary.insert(listOf(a.copy(id = env.ids.newId(), status = EntryStatus.DRAFT)))
            val before = env.outbox().size

            val copies =
                (
                    copy.copyMeal(
                        YESTERDAY,
                        MealSlotKeys.BREAKFAST,
                        DAY,
                        MealSlotKeys.SNACK,
                    ) as DomainResult.Success
                ).value

            assertEquals(2, copies.size)
            assertTrue(copies.none { it.id == a.id || it.id == b.id })
            assertEquals(setOf(DAY), copies.map { it.date }.toSet())
            assertEquals(setOf(MealSlotKeys.SNACK), copies.map { it.mealSlot }.toSet())
            assertEquals(listOf(100.0, 50.0), env.diary.entries(DAY, MealSlotKeys.SNACK).map { it.grams })
            assertEquals(370.0, copies.first().snapshot?.kcal ?: -1.0, EPS)
            assertEquals(2, env.outbox().size - before)
            assertEquals(4, env.diary.entries(YESTERDAY).size) // source untouched (3 confirmed + 1 draft)
        }

    @Test
    fun copyDayKeepsSlotsAndRepeatYesterdayCopiesOneSlot() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 70.0, YESTERDAY, MealSlotKeys.LUNCH)
            val before = env.outbox().size

            val whole = (copy.copyDay(YESTERDAY, DAY) as DomainResult.Success).value
            assertEquals(setOf(MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH), whole.map { it.mealSlot }.toSet())
            assertEquals(2, env.outbox().size - before)

            val repeated = (copy.repeatYesterdayMeal(DAY, MealSlotKeys.LUNCH) as DomainResult.Success).value
            assertEquals(listOf(70.0), repeated.map { it.grams })
            assertEquals(LocalDate(2026, 3, 10), repeated.single().date)
            assertEquals(3, env.diary.entries(DAY).size)
        }

    @Test
    fun favoritesToggleAndRecentFoods() =
        runTest {
            val oats = food()
            val toggle = ToggleFavorite(env.foods)
            assertEquals(DomainResult.Success(true), toggle(oats.id))
            assertEquals(setOf(oats.id), flowFirst(env.foods.observeFavoriteIds()))
            assertEquals(DomainResult.Success(false), toggle(oats.id))
            assertEquals(emptySet(), flowFirst(env.foods.observeFavoriteIds()))
            assertEquals(
                listOf("favorite", "favorite"),
                env.outbox().filter { it.entity == "favorite" }.map { it.entity },
            )
            assertEquals(listOf("upsert", "delete"), env.outbox().filter { it.entity == "favorite" }.map { it.op_type })

            val bread = food("Хлеб")
            add(oats.id, 10.0)
            env.clock.millis += 10
            add(bread.id, 10.0)
            assertEquals(listOf(bread.id, oats.id), flowFirst(env.foods.observeRecent()).map { it.id })
        }

    @Test
    fun searchIsCaseInsensitiveForCyrillic() =
        runTest {
            food("Овсянка Мистраль")
            food("Рис")
            assertEquals(listOf("Овсянка Мистраль"), flowFirst(env.foods.observeSearch("ОВСЯН")).map { it.name })
        }

    @Test
    fun recipeEntryUsesCookedWeightAndStaysEditableAfterSave() =
        runTest {
            val rice = food("Рис", Nutrients(350.0, 7.0, 1.0, 78.0))
            val chicken = food("Курица", Nutrients(120.0, 22.0, 3.0, 0.0))
            val saveRecipe = SaveRecipe(env.recipes, env.foods, env.ids, env.clock)
            val recipe =
                (
                    saveRecipe(
                        RecipeInput(
                            name = "Плов",
                            cookedWeightG = 500.0,
                            items =
                                listOf(
                                    RecipeItemInput(foodId = rice.id, grams = 200.0),
                                    RecipeItemInput(foodId = chicken.id, grams = 100.0),
                                ),
                        ),
                    ) as DomainResult.Success
                ).value

            val entry =
                (
                    addEntry(
                        AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfRecipe(recipe.id), Portion.Grams(250.0)),
                    ) as DomainResult.Success
                ).value
            assertEquals(410.0, entry.snapshot?.kcal ?: -1.0, 1e-6)
            assertEquals(recipe.id, entry.recipeId)
            assertNull(entry.foodId)

            // edit: drop chicken, change weight; the old diary snapshot is unchanged
            val edited =
                (
                    saveRecipe(
                        RecipeInput(
                            id = recipe.id,
                            name = "Плов постный",
                            cookedWeightG = 400.0,
                            items =
                                listOf(
                                    RecipeItemInput(id = recipe.items.first().id, foodId = rice.id, grams = 200.0),
                                ),
                        ),
                    ) as DomainResult.Success
                ).value
            val stored = env.recipes.get(recipe.id)
            assertEquals("Плов постный", stored?.name)
            assertEquals(1, stored?.items?.size)
            assertEquals(edited.createdAt, stored?.createdAt)
            assertEquals(
                410.0,
                env.diary
                    .get(entry.id)
                    ?.snapshot
                    ?.kcal ?: -1.0,
                1e-6,
            )
            assertEquals(1, flowFirst(env.recipes.observeAll()).size)
            assertTrue(env.outbox().any { it.entity == "recipe_item" && it.op_type == "delete" })

            assertTrue(env.recipes.delete(recipe.id))
            assertNull(env.recipes.get(recipe.id))
        }

    @Test
    fun waterAddUndoClampsAndCompletedFlagPersists() =
        runTest {
            assertEquals(DomainResult.Success(250), AddWater(env.diary)(DAY, 250))
            assertEquals(DomainResult.Success(750), AddWater(env.diary)(DAY, 500))
            assertEquals(DomainResult.Success(250), UndoWater(env.diary)(DAY, 500))
            assertEquals(DomainResult.Success(0), UndoWater(env.diary)(DAY, 500))
            assertTrue(AddWater(env.diary)(DAY, 0) is DomainResult.Failure)

            SetDayCompleted(env.diary)(DAY, true)
            val day = flowFirst(env.diary.observeDay(DAY))
            assertTrue(day.completed)
            assertEquals(0, day.waterMl)
            assertEquals(5, env.outbox().count { it.entity == "diary_day" })
        }

    @Test
    fun observeDayEmitsOnEveryChange() =
        runTest {
            val oats = food()
            env.diary.observeDay(DAY).test {
                assertEquals(0, awaitItem().entries.size)
                val entry = add(oats.id, 100.0)
                assertEquals(1, awaitItem().entries.size)
                AddWater(env.diary)(DAY, 200)
                assertEquals(200, awaitItem().waterMl)
                updateEntry(entry.id, Portion.Grams(200.0))
                assertEquals(740.0, awaitItem().totals.nutrients.kcal, EPS)
                DeleteDiaryEntry(env.diary)(entry.id)
                assertEquals(0, awaitItem().entries.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun mealSlotsSeedOnceAndAreRenamable() =
        runTest {
            env.slots.ensureDefaults()
            env.slots.ensureDefaults()
            assertEquals(0, env.outbox().size)
            assertEquals(
                listOf("Завтрак", "Обед", "Ужин", "Перекус"),
                flowFirst(env.slots.observeSlots()).map { it.name },
            )

            assertTrue(env.slots.rename(MealSlotKeys.SNACK, "Полдник"))
            assertTrue(env.slots.setHidden(MealSlotKeys.LUNCH, true))
            val custom = env.slots.add("Ночной", 23 * 60)
            env.slots.reorder(listOf(custom.key, MealSlotKeys.BREAKFAST))
            val slots = flowFirst(env.slots.observeSlots())
            assertEquals(custom.key, slots.first().key)
            assertEquals("Полдник", slots.first { it.key == MealSlotKeys.SNACK }.name)
            assertTrue(slots.first { it.key == MealSlotKeys.LUNCH }.hidden)
            assertFalse(env.slots.rename("missing", "x"))
            assertTrue(env.outbox().all { it.entity == "meal_slot" })
        }

    @Test
    fun manualFoodValidation() =
        runTest {
            val save = SaveManualFood(env.foods, env.ids, env.clock)
            assertEquals(
                DomainResult.Failure(DomainError.Invalid("name")),
                save(ManualFoodInput(name = " ", per100 = Nutrients.ZERO)),
            )
            assertEquals(
                DomainResult.Failure(DomainError.Invalid("per100")),
                save(ManualFoodInput(name = "x", per100 = Nutrients(-1.0, 0.0, 0.0, 0.0))),
            )
            val created = (save(ManualFoodInput(name = "x", per100 = Nutrients.ZERO)) as DomainResult.Success).value
            assertEquals(FoodSource.USER, created.source)
            assertEquals(FoodStatus.PENDING, created.status)
            assertTrue(save(ManualFoodInput(id = "nope", name = "x", per100 = Nutrients.ZERO)) is DomainResult.Failure)
        }
}

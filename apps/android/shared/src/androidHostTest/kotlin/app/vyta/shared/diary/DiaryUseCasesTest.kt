@file:Suppress("MagicNumber")

package app.vyta.shared.diary

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.UnitInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val EPS = 1e-9

class DiaryUseCasesTest : DbTest() {
    private val eggPer100 = Nutrients(157.0, 12.7, 11.5, 0.7)

    private fun failure(result: DomainResult<*>): DomainError = (result as DomainResult.Failure).error

    @Test
    fun unitPortionConvertsToGramsAndRejectsForeignUnit() =
        runTest {
            val egg = food("Яйцо", eggPer100, listOf(UnitInput(name = "шт", grams = 55.0)))
            val other = food("Хлеб")
            val unit = env.foods.units(egg.id).single()

            val entry =
                env
                    .addEntry(
                        AddEntryRequest(
                            DAY,
                            MealSlotKeys.BREAKFAST,
                            EntryTarget.OfFood(egg.id),
                            Portion.OfUnit(unit.id, 2.0),
                        ),
                    ).successOrFail()
            assertEquals(110.0, entry.grams, EPS)
            assertEquals(unit.id, entry.unitId)
            assertEquals(157.0 * 1.1, entry.snapshot?.kcal ?: -1.0, 1e-6)

            val foreign =
                env.addEntry(
                    AddEntryRequest(
                        DAY,
                        MealSlotKeys.BREAKFAST,
                        EntryTarget.OfFood(other.id),
                        Portion.OfUnit(unit.id, 1.0),
                    ),
                )
            assertEquals(DomainError.NotFound("food_unit", unit.id), failure(foreign))
        }

    @Test
    fun invalidAndTooLargePortionsAreRejected() =
        runTest {
            val oats = food()
            val egg = food("Яйцо", eggPer100, listOf(UnitInput(name = "упаковка", grams = 1500.0)))
            val pack = env.foods.units(egg.id).single()

            fun request(portion: Portion, target: String = oats.id) =
                AddEntryRequest(DAY, MealSlotKeys.LUNCH, EntryTarget.OfFood(target), portion)

            for (bad in listOf(0.0, -5.0, Double.NaN, 5000.1)) {
                assertEquals(DomainError.Invalid("grams"), failure(env.addEntry(request(Portion.Grams(bad)))))
            }
            env.addEntry(request(Portion.Grams(5000.0))).successOrFail()
            assertEquals(
                DomainError.Invalid("quantity"),
                failure(env.addEntry(request(Portion.OfUnit(pack.id, 0.0), egg.id))),
            )
            // 4 x 1500 g = 6000 g exceeds the per-entry cap
            assertEquals(
                DomainError.Invalid("grams"),
                failure(env.addEntry(request(Portion.OfUnit(pack.id, 4.0), egg.id))),
            )
        }

    @Test
    fun unknownMealSlotIsRejectedOnAddUpdateAndCopy() =
        runTest {
            val entry = add(food().id, 100.0)

            val added =
                env.addEntry(
                    AddEntryRequest(DAY, "nope", EntryTarget.OfFood(entry.foodId!!), Portion.Grams(10.0)),
                )
            assertEquals(DomainError.Invalid("mealSlot"), failure(added))
            assertEquals(DomainError.Invalid("mealSlot"), failure(env.updateEntry(entry.id, mealSlot = "nope")))
            assertEquals(
                DomainError.Invalid("mealSlot"),
                failure(env.copy.copyMeal(DAY, MealSlotKeys.BREAKFAST, YESTERDAY, "nope")),
            )
        }

    @Test
    fun updateGramsRescalesSnapshotMovesMealAndEnqueuesOp() =
        runTest {
            val entry = add(food().id, 100.0)
            val before = env.outbox().size
            env.clock.millis += 1000

            val updated = env.updateEntry(entry.id, Portion.Grams(200.0), MealSlotKeys.DINNER).successOrFail()

            assertEquals(740.0, updated.snapshot?.kcal ?: -1.0, EPS)
            assertEquals(MealSlotKeys.DINNER, env.diary.get(entry.id)?.mealSlot)
            assertEquals(env.clock.millis, updated.updatedAt)
            assertEquals(1, env.outbox().size - before)
        }

    @Test
    fun updateWithUnitPortionRescalesAndKeepsUnitId() =
        runTest {
            val egg = food("Яйцо", eggPer100, listOf(UnitInput(name = "шт", grams = 55.0)))
            val unit = env.foods.units(egg.id).single()
            val entry = add(egg.id, 100.0)

            val updated = env.updateEntry(entry.id, Portion.OfUnit(unit.id, 3.0)).successOrFail()

            assertEquals(165.0, updated.grams, EPS)
            assertEquals(unit.id, updated.unitId)
            assertEquals(157.0 * 1.65, updated.snapshot?.kcal ?: -1.0, 1e-6)
        }

    @Test
    fun updateOfMissingEntryIsNotFound() =
        runTest {
            assertEquals(
                DomainError.NotFound("diary_entry", "ghost"),
                failure(env.updateEntry("ghost", Portion.Grams(1.0))),
            )
        }

    @Test
    fun updateWithIdenticalContentDoesNotBumpOrEnqueue() =
        runTest {
            val entry = add(food().id, 100.0)
            val before = env.outbox().size
            env.clock.millis += 1000

            val result = env.updateEntry(entry.id, Portion.Grams(100.0), MealSlotKeys.BREAKFAST).successOrFail()

            assertEquals(entry, result)
            assertEquals(before, env.outbox().size)
            assertEquals(entry.updatedAt, env.diary.get(entry.id)?.updatedAt)
        }

    @Test
    fun catalogEditDoesNotChangePastSnapshot() =
        runTest {
            val oats = food()
            val entry = add(oats.id, 100.0)
            env
                .saveFood(
                    ManualFoodInput(id = oats.id, name = "Овсянка", per100 = Nutrients(1.0, 1.0, 1.0, 1.0)),
                ).successOrFail()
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
    fun deleteUseCaseReportsMissing() =
        runTest {
            val entry = add(food().id, 100.0)
            assertTrue(DeleteDiaryEntry(env.diary)(entry.id) is DomainResult.Success)
            assertEquals(DomainError.NotFound("diary_entry", entry.id), failure(DeleteDiaryEntry(env.diary)(entry.id)))
        }

    @Test
    fun copyMealCreatesNewIdsAndOpsSkipsDraftsAndSetsUpdatedEqualCreated() =
        runTest {
            val oats = food()
            val a = add(oats.id, 100.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            env.clock.millis += 1 // distinct created_at: same-millisecond ties are ordered by random id
            val b = add(oats.id, 50.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 70.0, YESTERDAY, MealSlotKeys.LUNCH)
            env.diary.insert(listOf(a.copy(id = env.ids.newId(), status = EntryStatus.DRAFT)))
            val before = env.outbox().size

            val copies = env.copy.copyMeal(YESTERDAY, MealSlotKeys.BREAKFAST, DAY, MealSlotKeys.SNACK).successOrFail()

            assertEquals(2, copies.size)
            assertTrue(copies.none { it.id == a.id || it.id == b.id })
            assertEquals(setOf(DAY), copies.map { it.date }.toSet())
            assertEquals(setOf(MealSlotKeys.SNACK), copies.map { it.mealSlot }.toSet())
            assertTrue(copies.all { it.createdAt == it.updatedAt })
            assertEquals(listOf(100.0, 50.0), env.diary.entries(DAY, MealSlotKeys.SNACK).map { it.grams })
            assertEquals(2, env.outbox().size - before)
            assertEquals(4, env.diary.entries(YESTERDAY).size) // source untouched: 3 confirmed + 1 draft
        }

    @Test
    fun copyDayKeepsSlotsAndRepeatYesterdayCopiesOneSlot() =
        runTest {
            val oats = food()
            add(oats.id, 100.0, YESTERDAY, MealSlotKeys.BREAKFAST)
            add(oats.id, 70.0, YESTERDAY, MealSlotKeys.LUNCH)
            val before = env.outbox().size

            val whole = env.copy.copyDay(YESTERDAY, DAY).successOrFail()
            assertEquals(setOf(MealSlotKeys.BREAKFAST, MealSlotKeys.LUNCH), whole.map { it.mealSlot }.toSet())
            assertEquals(2, env.outbox().size - before)

            val repeated = env.copy.repeatYesterdayMeal(DAY, MealSlotKeys.LUNCH).successOrFail()
            assertEquals(listOf(70.0), repeated.map { it.grams })
            assertEquals(DAY, repeated.single().date)
            assertEquals(3, env.diary.entries(DAY).size)
        }

    @Test
    fun waterUseCasesAppendAndUndo() =
        runTest {
            val add = AddWater(env.diary)
            val undo = UndoWater(env.diary)
            add(DAY, 250).successOrFail()
            env.clock.millis += 1
            add(DAY, 500).successOrFail()
            undo(DAY).successOrFail()
            assertEquals(
                250,
                env.diary
                    .observeDay(DAY)
                    .first()
                    .waterMl,
            )
            assertTrue(add(DAY, 0) is DomainResult.Failure)
            undo(DAY).successOrFail()
            assertTrue(undo(DAY) is DomainResult.Failure)
            assertTrue(SetDayCompleted(env.diary)(DAY, true) is DomainResult.Success)
        }
}

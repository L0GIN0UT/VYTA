@file:Suppress("MagicNumber")

package app.vyta.shared.food

import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FoodTest : DbTest() {
    private val oats = Nutrients(370.0, 13.0, 7.0, 60.0, fiber = 10.0)

    private fun failure(result: DomainResult<*>): DomainError = (result as DomainResult.Failure).error

    private suspend fun seed(
        source: FoodSource,
        status: FoodStatus,
        shared: Boolean = false,
    ): Food {
        val food = Food("seed-$source", null, "Каша", null, oats, source, status, 1, 1, shareRequested = shared)
        env.foods.save(food, emptyList())
        return food
    }

    @Test
    fun newManualFoodIsUserOwnedAndPrivateByDefault() =
        runTest {
            val saved = env.saveFood(ManualFoodInput(name = " Каша ", per100 = oats)).successOrFail()
            assertEquals(FoodSource.USER, saved.food.source)
            assertEquals(FoodStatus.PRIVATE, saved.food.status)
            assertEquals(false, saved.food.shareRequested)
            assertEquals("Каша", saved.food.name)
            assertEquals(null, saved.copiedFromId)
        }

    @Test
    fun newManualFoodOfferedToTheCatalogIsPending() =
        runTest {
            val saved =
                env.saveFood(ManualFoodInput(name = "Каша", per100 = oats, shareRequested = true)).successOrFail()
            assertEquals(FoodStatus.PENDING, saved.food.status)
            assertEquals(true, env.foods.get(saved.food.id)?.shareRequested)
        }

    @Test
    fun editingNonUserFoodCreatesUserCopy() =
        runTest {
            val original = seed(FoodSource.OFF, FoodStatus.APPROVED)

            val saved =
                env
                    .saveFood(
                        ManualFoodInput(id = original.id, name = "Моя каша", per100 = oats),
                    ).successOrFail()

            assertNotEquals(original.id, saved.food.id)
            assertEquals(original.id, saved.copiedFromId)
            assertEquals(FoodSource.USER, saved.food.source)
            assertEquals(FoodStatus.PRIVATE, saved.food.status)
            val untouched = env.foods.get(original.id)
            assertEquals("Каша", untouched?.name)
            assertEquals(FoodSource.OFF, untouched?.source)
        }

    @Test
    fun editingApprovedUserFoodSendsItBackToPending() =
        runTest {
            val mine = seed(FoodSource.USER, FoodStatus.APPROVED, shared = true)
            val saved = env.saveFood(ManualFoodInput(id = mine.id, name = "Каша 2", per100 = oats)).successOrFail()
            assertEquals(mine.id, saved.food.id)
            assertEquals(FoodStatus.PENDING, saved.food.status)
            assertEquals(mine.createdAt, saved.food.createdAt)
        }

    @Test
    fun implausibleValuesAreHardErrorsWithFieldName() =
        runTest {
            fun input(n: Nutrients) = ManualFoodInput(name = "x", per100 = n)
            assertEquals(DomainError.Invalid("name"), failure(env.saveFood(ManualFoodInput(name = " ", per100 = oats))))
            assertEquals(DomainError.Invalid("kcal"), failure(env.saveFood(input(oats.copy(kcal = 1000.0)))))
            assertEquals(DomainError.Invalid("kcal"), failure(env.saveFood(input(oats.copy(kcal = -1.0)))))
            assertEquals(
                DomainError.Invalid("macros"),
                failure(env.saveFood(input(Nutrients(400.0, 50.0, 50.0, 50.0)))),
            )
            assertEquals(DomainError.Invalid("sugar"), failure(env.saveFood(input(oats.copy(sugar = 70.0)))))
            assertEquals(DomainError.Invalid("salt"), failure(env.saveFood(input(oats.copy(salt = 120.0)))))
        }

    @Test
    fun kcalMismatchIsAWarningNotAnError() =
        runTest {
            val saved =
                env
                    .saveFood(
                        ManualFoodInput(name = "Странная", per100 = Nutrients(800.0, 1.0, 1.0, 1.0)),
                    ).successOrFail()
            assertEquals(listOf<FoodWarning>(FoodWarning.KcalMismatch), saved.warnings)
            assertTrue(
                env
                    .saveFood(ManualFoodInput(name = "Норм", per100 = oats))
                    .successOrFail()
                    .warnings
                    .isEmpty(),
            )
        }

    @Test
    fun unitInputsAreValidated() =
        runTest {
            fun withUnits(vararg units: UnitInput) = ManualFoodInput(name = "x", per100 = oats, units = units.toList())
            assertEquals(
                DomainError.Invalid("units"),
                failure(env.saveFood(withUnits(UnitInput(name = "", grams = 5.0)))),
            )
            assertEquals(
                DomainError.Invalid("units"),
                failure(env.saveFood(withUnits(UnitInput(name = "шт", grams = 0.0)))),
            )
            assertEquals(
                DomainError.Invalid("units"),
                failure(env.saveFood(withUnits(UnitInput(name = "шт", grams = 2000.1)))),
            )
            assertEquals(
                DomainError.Invalid("units"),
                failure(env.saveFood(withUnits(UnitInput(id = "", name = "шт", grams = 5.0)))),
            )
            // a unit id on a brand new food cannot exist under it
            assertEquals(
                DomainError.Invalid("units"),
                failure(env.saveFood(withUnits(UnitInput(id = "u", name = "шт", grams = 5.0)))),
            )
            env.saveFood(withUnits(UnitInput(name = "упаковка", grams = 2000.0))).successOrFail()
        }

    @Test
    fun unitIdOfAnotherFoodIsRejectedAndRemovedUnitIsTombstonedWithDeleteOp() =
        runTest {
            val egg =
                food(
                    "Яйцо",
                    oats,
                    listOf(UnitInput(name = "шт", grams = 55.0), UnitInput(name = "ложка", grams = 10.0)),
                )
            val other = food("Хлеб", oats, listOf(UnitInput(name = "кусок", grams = 30.0)))
            val units = env.foods.units(egg.id)
            val foreignId =
                env.foods
                    .units(other.id)
                    .single()
                    .id

            val foreign =
                env.saveFood(
                    ManualFoodInput(
                        id = egg.id,
                        name = "Яйцо",
                        per100 = oats,
                        units = listOf(UnitInput(foreignId, "x", 1.0)),
                    ),
                )
            assertEquals(DomainError.Invalid("units"), failure(foreign))

            val keep = units.first { it.name == "шт" }
            val drop = units.first { it.name == "ложка" }
            env.clock.millis += 10
            env
                .saveFood(
                    ManualFoodInput(
                        id = egg.id,
                        name = "Яйцо",
                        per100 = oats,
                        units = listOf(UnitInput(keep.id, "шт", 55.0)),
                    ),
                ).successOrFail()

            assertEquals(listOf(keep.id), env.foods.units(egg.id).map { it.id })
            val deleteOps = outboxOf("food_unit").filter { it.op_type == "delete" }
            assertEquals(listOf(drop.id), deleteOps.map { it.entity_id })
            assertTrue(deleteOps.single().payload.contains("\"deleted_at\""))
        }

    @Test
    fun editingACopyReusesNoOriginalUnitIds() =
        runTest {
            val original = seed(FoodSource.OFF, FoodStatus.APPROVED)
            env.foods.save(original, listOf(FoodUnit("orig-unit", original.id, "шт", 50.0)))

            val saved =
                env
                    .saveFood(
                        ManualFoodInput(
                            id = original.id,
                            name = "Моя",
                            per100 = oats,
                            units = listOf(UnitInput("orig-unit", "шт", 50.0)),
                        ),
                    ).successOrFail()

            val copyUnits = env.foods.units(saved.food.id)
            assertEquals(1, copyUnits.size)
            assertNotEquals("orig-unit", copyUnits.single().id)
            assertEquals(listOf("orig-unit"), env.foods.units(original.id).map { it.id })
        }

    @Test
    fun savingUnchangedFoodWritesNothing() =
        runTest {
            val saved = food("Яйцо", oats, listOf(UnitInput(name = "шт", grams = 55.0)))
            val unit = env.foods.units(saved.id).single()
            val before = env.outbox().size
            env.clock.millis += 1000

            env.foods.save(env.foods.get(saved.id)!!, listOf(unit))

            assertEquals(before, env.outbox().size)
        }

    @Test
    fun favoritesToggleWithMonotonicTimestamps() =
        runTest {
            val food = food()
            val toggle = ToggleFavorite(env.foods)
            assertEquals(DomainResult.Success(true), toggle(food.id))
            assertEquals(setOf(food.id), env.foods.observeFavoriteIds().first())
            assertEquals(DomainResult.Success(false), toggle(food.id))
            assertEquals(emptySet(), env.foods.observeFavoriteIds().first())
            assertEquals(DomainResult.Success(true), toggle(food.id))
            val ops = outboxOf("favorite")
            assertEquals(listOf("upsert", "delete", "upsert"), ops.map { it.op_type })
            val stamps = ops.map { Regex("\"updated_at\":([0-9]+)").find(it.payload)!!.groupValues[1].toLong() }
            assertEquals(stamps.sorted().distinct(), stamps)
            assertEquals(DomainError.NotFound("food", "x"), failure(toggle("x")))
        }

    @Test
    fun recentFoodsComeLastUsedFirst() =
        runTest {
            val first = food()
            val second = food("Хлеб")
            add(first.id, 10.0)
            env.clock.millis += 10
            add(second.id, 10.0)
            assertEquals(
                listOf(second.id, first.id),
                env.foods
                    .observeRecent()
                    .first()
                    .map { it.id },
            )
        }

    @Test
    fun searchIgnoresCaseYoAndTreatsWildcardsLiterally() =
        runTest {
            food("Овсянка Мистраль")
            food("Рис")
            food("Мёд")
            food("100% сок")
            food("Квас_лёгкий")

            suspend fun names(q: String) =
                env.foods
                    .observeSearch(q)
                    .first()
                    .map { it.name }

            assertEquals(listOf("Овсянка Мистраль"), names("ОВСЯН"))
            assertEquals(listOf("Мёд"), names("мед"))
            assertEquals(listOf("Мёд"), names("МЁД"))
            assertEquals(listOf("100% сок"), names("%"))
            assertEquals(listOf("Квас_лёгкий"), names("_"))
            assertEquals(emptyList(), names("^"))
        }

    @Test
    fun foodOfAnotherUserIsCopiedNotEditedInPlace() =
        runTest {
            env.guard.onLogin("user-a")
            val theirs =
                Food(
                    "theirs",
                    null,
                    "Чужая",
                    null,
                    oats,
                    FoodSource.USER,
                    FoodStatus.APPROVED,
                    1,
                    1,
                    createdBy = "user-b",
                )
            env.foods.save(theirs, emptyList())

            val saved = env.saveFood(ManualFoodInput(id = theirs.id, name = "Моя", per100 = oats)).successOrFail()

            assertNotEquals(theirs.id, saved.food.id)
            assertEquals(theirs.id, saved.copiedFromId)
            assertEquals("user-a", saved.food.createdBy)
            assertEquals("Чужая", env.foods.get(theirs.id)?.name)
        }

    @Test
    fun ownFoodIsEditedInPlaceAndFoodsMadeWhileLoggedOutAreAdoptedOnFirstLogin() =
        runTest {
            val offline = food("Офлайн")
            assertEquals(null, offline.createdBy)

            env.guard.onLogin("user-a")

            assertEquals("user-a", env.foods.get(offline.id)?.createdBy)
            val saved = env.saveFood(ManualFoodInput(id = offline.id, name = "Офлайн 2", per100 = oats)).successOrFail()
            assertEquals(offline.id, saved.food.id)
            assertEquals(null, saved.copiedFromId)
        }

    @Test
    fun savingNeverRevivesATombstonedFood() =
        runTest {
            val saved = food("Удалённая")
            env.driver.execute(null, "UPDATE foods SET deleted_at = updated_at + 1, updated_at = updated_at + 1", 0)
            val before = env.outbox().size

            env.foods.save(saved.copy(name = "Воскресла"), emptyList())

            assertEquals(null, env.foods.get(saved.id))
            assertEquals(before, env.outbox().size)
        }

    @Test
    fun removedUnitTombstoneUsesOneTimestampForDeletedAtAndUpdatedAt() =
        runTest {
            val egg = food("Яйцо", oats, listOf(UnitInput(name = "шт", grams = 55.0)))
            env.clock.millis += 10
            env.saveFood(ManualFoodInput(id = egg.id, name = "Яйцо", per100 = oats)).successOrFail()

            val payload = outboxOf("food_unit").last().payload
            val updated = Regex("\"updated_at\":([0-9]+)").find(payload)!!.groupValues[1]
            val deleted = Regex("\"deleted_at\":([0-9]+)").find(payload)!!.groupValues[1]
            assertEquals(updated, deleted)
        }
}

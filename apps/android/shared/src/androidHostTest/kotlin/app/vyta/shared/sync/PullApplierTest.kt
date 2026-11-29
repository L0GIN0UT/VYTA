@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.MealSlotPayload
import app.vyta.shared.diary.WaterEntryPayload
import app.vyta.shared.food.FavoritePayload
import app.vyta.shared.food.FoodPayload
import app.vyta.shared.food.FoodUnitPayload
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.RecipePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PullApplierTest : DbTest() {
    private val logger = RecordingSyncLogger()
    private val applier get() = PullApplier(env.database, Dispatchers.Unconfined, logger)

    private fun <T> change(
        entity: OutboxEntity,
        entityId: String,
        opId: String,
        serializer: KSerializer<T>,
        payload: T,
    ) = PullChangeDto(entity.dbValue, entityId, opId, VytaJson.encodeToJsonElement(serializer, payload).jsonObject)

    private fun page(
        vararg changes: PullChangeDto,
        cursor: String = "c1",
        hasMore: Boolean = false,
    ) = PullResponse(changes.toList(), cursor, hasMore)

    private fun water(
        id: String,
        updatedAt: Long,
        ml: Int = 250,
        deletedAt: Long? = null,
    ) = change(
        OutboxEntity.WATER_ENTRY,
        id,
        "op-server",
        WaterEntryPayload.serializer(),
        WaterEntryPayload(id, "2026-03-10", ml, 1, updatedAt, deletedAt),
    )

    private fun waterRow(id: String) =
        env.database.diaryQueries
            .selectWaterAnyById(id)
            .executeAsOneOrNull()

    private suspend fun login() = env.guard.onLogin("user-1")

    @Test
    fun serverIsAuthoritativeWithoutAPendingOpEvenWhenLocalIsNewer() =
        runTest {
            login()
            applier.apply("user-1", page(water("w1", updatedAt = 500)))
            assertEquals(500L, waterRow("w1")?.updated_at)

            val result = applier.apply("user-1", page(water("w1", updatedAt = 100, ml = 300)))

            assertEquals(PageResult.Applied(1, 0), result)
            assertEquals(100L, waterRow("w1")?.updated_at)
            assertEquals(300L, waterRow("w1")?.ml)
        }

    @Test
    fun withAPendingOpTheServerRowWinsOnlyWithAGreaterUpdatedAtThenOpId() =
        runTest {
            login()
            env.clock.millis = 1000
            val local = env.diary.addWater(DAY, 200)
            val pendingOp = env.outbox().single().op_id
            val localUpdatedAt =
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .updated_at

            applier.apply("user-1", page(water(local.id, localUpdatedAt - 1, ml = 111)))
            assertEquals(200L, waterRow(local.id)?.ml, "older server row must not overwrite a pending local edit")

            // Equal updated_at: the greater op_id wins.
            val lower = water(local.id, localUpdatedAt, ml = 222).copy(opId = "/" + pendingOp.drop(1))
            applier.apply("user-1", page(lower))
            assertEquals(200L, waterRow(local.id)?.ml)
            val higher = water(local.id, localUpdatedAt, ml = 333).copy(opId = "z" + pendingOp)
            applier.apply("user-1", page(higher))
            assertEquals(333L, waterRow(local.id)?.ml)

            applier.apply("user-1", page(water(local.id, localUpdatedAt + 1, ml = 444)))
            assertEquals(444L, waterRow(local.id)?.ml)
        }

    @Test
    fun aLocalTombstoneWithAPendingDeleteIsNotRevivedByPull() =
        runTest {
            login()
            val entry = add(food().id, 100.0)
            env.diary.delete(entry.id)
            val tombstone =
                env.database.diaryQueries
                    .selectEntryAnyById(entry.id)
                    .executeAsOne()
            env.database.outboxQueries.selectAll(100).executeAsList().filter { it.op_type == "upsert" }.forEach {
                env.database.outboxQueries.deleteByOpId(it.op_id)
            }

            val live =
                DiaryEntryPayload(
                    entry.id,
                    "2026-03-10",
                    "breakfast",
                    foodId = entry.foodId,
                    grams = 999.0,
                    nutrientsSnapshot = Nutrients(1.0, 1.0, 1.0, 1.0),
                    status = "confirmed",
                    createdAt = 1,
                    updatedAt = tombstone.updated_at + 10,
                )
            val result =
                applier.apply(
                    "user-1",
                    page(change(OutboxEntity.DIARY_ENTRY, entry.id, "op-x", DiaryEntryPayload.serializer(), live)),
                )

            assertEquals(PageResult.Applied(0, 1), result)
            assertNotNull(
                env.database.diaryQueries
                    .selectEntryAnyById(entry.id)
                    .executeAsOne()
                    .deleted_at,
            )
            assertNull(env.diary.get(entry.id))
        }

    @Test
    fun aServerTombstoneOverwritesALocalTombstone() =
        runTest {
            login()
            val entry = env.diary.addWater(DAY, 200)
            env.diary.undoLastWater(DAY)
            val localDeletedAt = waterRow(entry.id)?.deleted_at ?: error("tombstone expected")
            env.database.outboxQueries.selectAll(100).executeAsList().forEach {
                env.database.outboxQueries.deleteByOpId(it.op_id)
            }

            applier.apply("user-1", page(water(entry.id, localDeletedAt + 50, deletedAt = localDeletedAt + 50)))

            assertEquals(localDeletedAt + 50, waterRow(entry.id)?.deleted_at)
            assertEquals(localDeletedAt + 50, waterRow(entry.id)?.updated_at)
        }

    @Test
    fun serverTombstoneWinsEvenOverAPendingLocalEdit() =
        runTest {
            login()
            val local = env.diary.addWater(DAY, 200)
            val updatedAt =
                env.database.diaryQueries
                    .selectWaterAnyById(local.id)
                    .executeAsOne()
                    .updated_at

            applier.apply("user-1", page(water(local.id, updatedAt - 50, deletedAt = updatedAt - 50)))

            assertEquals(updatedAt - 50, waterRow(local.id)?.deleted_at)
        }

    @Test
    fun favoritesCanBeRevivedByANewerServerRow() =
        runTest {
            login()
            val oats = food()
            env.foods.toggleFavorite(oats.id)
            env.foods.toggleFavorite(oats.id)
            env.database.outboxQueries.selectAll(100).executeAsList().forEach {
                env.database.outboxQueries.deleteByOpId(it.op_id)
            }
            val localUpdatedAt =
                env.database.foodQueries
                    .selectFavorite(oats.id)
                    .executeAsOne()
                    .updated_at

            applier.apply(
                "user-1",
                page(
                    change(
                        OutboxEntity.FAVORITE,
                        oats.id,
                        "op-f",
                        FavoritePayload.serializer(),
                        FavoritePayload(oats.id, localUpdatedAt + 5),
                    ),
                ),
            )

            assertEquals(setOf(oats.id), env.foods.observeFavoriteIds().first())
        }

    @Test
    fun aServerFavoriteTombstoneFollowsPlainLastWriteWins() =
        runTest {
            login()
            val oats = food()
            env.foods.toggleFavorite(oats.id)
            val localUpdatedAt =
                env.database.foodQueries
                    .selectFavorite(oats.id)
                    .executeAsOne()
                    .updated_at

            fun tombstone(at: Long, opId: String) =
                change(
                    OutboxEntity.FAVORITE,
                    oats.id,
                    opId,
                    FavoritePayload.serializer(),
                    FavoritePayload(oats.id, at, at),
                )

            // A pending local favorite op that is newer than the server tombstone keeps the favorite.
            applier.apply("user-1", page(tombstone(localUpdatedAt - 1, "op-s")))
            assertEquals(setOf(oats.id), env.foods.observeFavoriteIds().first())

            // A newer server tombstone wins over the pending op.
            applier.apply("user-1", page(tombstone(localUpdatedAt + 1, "op-s")))
            assertEquals(emptySet(), env.foods.observeFavoriteIds().first())
        }

    @Test
    fun applyingNeverWritesToTheOutboxAndSavesTheCursorWithTheRows() =
        runTest {
            login()
            val before = env.outbox().size

            applier.apply("user-1", page(water("w1", 5), water("w2", 6), cursor = "cursor-7", hasMore = true))

            assertEquals(before, env.outbox().size)
            assertEquals("cursor-7", env.syncState.get(SyncStateStore.PULL_CURSOR))
            assertNotNull(waterRow("w1"))
            assertNotNull(waterRow("w2"))
        }

    @Test
    fun aFailureInTheMiddleOfAPageLeavesRowsAndCursorUnchanged() =
        runTest {
            login()
            env.syncState.set(SyncStateStore.PULL_CURSOR, "old")
            env.driver.execute(
                null,
                "CREATE TRIGGER boom BEFORE INSERT ON recipes BEGIN SELECT RAISE(ABORT, 'injected'); END",
                0,
            )
            val recipe =
                change(
                    OutboxEntity.RECIPE,
                    "r1",
                    "op-r",
                    RecipePayload.serializer(),
                    RecipePayload("r1", "Плов", 500.0, 1, 2),
                )

            val failure = runCatching { applier.apply("user-1", page(water("w1", 5), recipe, cursor = "new")) }

            assertTrue(failure.isFailure)
            assertNull(waterRow("w1"), "rows applied before the failure must be rolled back")
            assertEquals("old", env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun invalidRowsAreSkippedAndLoggedWithoutValuesWhileTheRestOfThePageApplies() =
        runTest {
            login()
            val badGrams = water("w-bad", 5, ml = 0)
            val badKey = water("w-other", 5).copy(entityId = "w-mismatch")
            val nulName =
                change(
                    OutboxEntity.MEAL_SLOT,
                    "slot-nul",
                    "op",
                    MealSlotPayload.serializer(),
                    MealSlotPayload("slot-nul", "a\u0000b", 5, 60, false, 1),
                )
            val capped =
                change(
                    OutboxEntity.MEAL_SLOT,
                    "slot-cap",
                    "op",
                    MealSlotPayload.serializer(),
                    MealSlotPayload("slot-cap", "Ок", 1_000_001, 60, false, 1),
                )
            val bidi =
                change(
                    OutboxEntity.MEAL_SLOT,
                    "slot-bidi",
                    "op",
                    MealSlotPayload.serializer(),
                    MealSlotPayload("slot-bidi", "a‮b", 1, 60, false, 1),
                )
            val unknown = PullChangeDto("galaxy", "g1", "op", JsonObject(emptyMap()))
            val garbage =
                PullChangeDto(
                    "water_entry",
                    "w-garbage",
                    "op",
                    JsonObject(
                        mapOf("id" to JsonArray(emptyList())),
                    ),
                )

            val result =
                applier.apply(
                    "user-1",
                    page(badGrams, badKey, unknown, garbage, nulName, capped, bidi, water("w-ok", 5)),
                )

            assertEquals(PageResult.Applied(1, 7), result)
            val longEntity = PullChangeDto("x".repeat(500), "y".repeat(500), "op", JsonObject(emptyMap()))
            applier.apply("user-1", page(longEntity))
            assertTrue(logger.messages.last().length < 120, "server-controlled names are truncated in the log")
            assertNotNull(waterRow("w-ok"))
            assertNull(waterRow("w-bad"))
            assertEquals(8, logger.messages.size)
            assertTrue(logger.messages.all { "250" !in it && "2026-03-10" !in it })
            assertTrue(logger.messages.any { "water_entry/w-bad" in it })
        }

    @Test
    fun ownerMismatchWritesNothing() =
        runTest {
            login()
            env.syncState.set(SyncStateStore.PULL_CURSOR, "old")

            assertEquals(PageResult.OwnerMismatch, applier.apply("someone-else", page(water("w1", 5), cursor = "new")))

            assertNull(waterRow("w1"))
            assertEquals("old", env.syncState.get(SyncStateStore.PULL_CURSOR))
        }

    @Test
    fun pulledUserFoodsBelongToTheOwnerAndAreSearchable() =
        runTest {
            login()
            val payload =
                FoodPayload(
                    "f-1",
                    null,
                    "Ёжик в тумане",
                    null,
                    Nutrients(100.0, 1.0, 1.0, 1.0),
                    "user",
                    "pending",
                    1,
                    2,
                )
            val unit = FoodUnitPayload("u-1", "f-1", "шт", 55.0, 3)

            applier.apply(
                "user-1",
                page(
                    change(OutboxEntity.FOOD, "f-1", "op-1", FoodPayload.serializer(), payload),
                    change(OutboxEntity.FOOD_UNIT, "u-1", "op-2", FoodUnitPayload.serializer(), unit),
                ),
            )

            val food = env.foods.get("f-1")
            assertEquals("user-1", food?.createdBy)
            assertEquals(
                listOf("f-1"),
                env.foods
                    .observeSearch("ежик")
                    .first()
                    .map { it.id },
            )
            assertEquals(55.0, env.foods.unit("u-1")?.grams)
        }

    @Test
    fun aUnitMayArriveBeforeItsFoodBecauseTheFoodWasEditedLater() =
        runTest {
            login()
            val unit = FoodUnitPayload("u-1", "f-late", "шт", 55.0, 3)
            val result =
                applier.apply(
                    "user-1",
                    page(change(OutboxEntity.FOOD_UNIT, "u-1", "op-2", FoodUnitPayload.serializer(), unit)),
                )
            assertEquals(PageResult.Applied(1, 0), result)
        }

    @Test
    fun aPulledMealSlotBeatsTheSeed() =
        runTest {
            login()
            val slot = MealSlotPayload(MealSlotKeys.LUNCH, "Обед дома", 1, 750, true, 42)
            applier.apply(
                "user-1",
                page(change(OutboxEntity.MEAL_SLOT, MealSlotKeys.LUNCH, "op", MealSlotPayload.serializer(), slot)),
            )

            val stored = env.slots.get(MealSlotKeys.LUNCH)
            assertEquals("Обед дома", stored?.name)
            assertTrue(stored?.hidden == true)
        }

    @Test
    fun theWholeContractFixtureAppliesWithoutSkippingAnything() =
        runTest {
            login()
            val changes =
                readGoldenOps().map { it.jsonObject }.map { op ->
                    PullChangeDto(
                        op.getValue("entity").jsonPrimitive.content,
                        op.getValue("entity_id").jsonPrimitive.content,
                        op.getValue("op_id").jsonPrimitive.content,
                        op.getValue("payload").jsonObject,
                    )
                }

            val result = applier.apply("user-1", PullResponse(changes, "end", false))

            assertEquals(PageResult.Applied(changes.size, 0), result)
            assertIs<PageResult.Applied>(result)
            assertTrue(logger.messages.isEmpty())
            val entry = env.diary.get("019ab697-e805-7a50-8a50-5f0000000005")
            assertEquals(150.0, entry?.grams)
            assertNull(env.diary.get("019ab697-e807-7a70-8a70-5f0000000007"), "tombstoned entry stays hidden")
            assertFalse(
                env.foods
                    .observeFavoriteIds()
                    .first()
                    .isNotEmpty(),
                "favorite delete is the last op",
            )
            assertEquals(0, env.outbox().size)
        }
}

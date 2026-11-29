@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.Portion
import app.vyta.shared.diary.TestEnv
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val USER = "user-1"
private val DAY = LocalDate(2026, 3, 10)

/** One phone: its own database and engine, talking to the shared server. */
private class Device(
    server: SyncApi,
    pullLimit: Int = SyncEngine.PULL_LIMIT,
) {
    val env = TestEnv()
    val auth = FakeAuthRepository()
    val logger = RecordingSyncLogger()
    val engine =
        SyncEngine(
            auth,
            env.guard,
            server,
            OutboxPusher(env.database, server, Dispatchers.Unconfined),
            PullApplier(env.database, Dispatchers.Unconfined, logger),
            env.syncState,
            logger,
            env.clock,
            SyncLock(),
            RequeueDeadOps(env.database, Dispatchers.Unconfined),
            "1.0",
            pullLimit = pullLimit,
        )

    suspend fun signIn() {
        env.slots.ensureDefaults()
        env.guard.onLogin(USER)
        auth.signIn(USER)
    }

    suspend fun sync() = engine.sync()

    fun setTime(millis: Long) {
        env.clock.millis = millis
    }

    suspend fun createEntry(grams: Double): DiaryEntry {
        val per100 = Nutrients(370.0, 13.0, 7.0, 60.0)
        val food = env.saveFood(ManualFoodInput(name = "Овсянка", per100 = per100)).successOrFail().food
        val request = AddEntryRequest(DAY, MealSlotKeys.BREAKFAST, EntryTarget.OfFood(food.id), Portion.Grams(grams))
        return env.addEntry(request).successOrFail()
    }

    suspend fun editGrams(id: String, grams: Double) {
        val current = env.diary.get(id) ?: error("entry $id missing")
        env.diary.update(current.copy(grams = grams))
    }

    suspend fun grams(id: String): Double? = env.diary.get(id)?.grams

    /** The local row re-encoded exactly like an outbox payload, including tombstone stamps. */
    fun wireRow(id: String): JsonObject {
        val row =
            env.database.diaryQueries
                .selectEntryAnyById(id)
                .executeAsOne()
        val payload =
            DiaryEntryPayload(
                id = row.id,
                date = row.date,
                mealSlot = row.meal_slot,
                foodId = row.food_id,
                recipeId = row.recipe_id,
                grams = row.grams,
                unitId = row.unit_id,
                nutrientsSnapshot =
                    row.nutrients_snapshot?.let {
                        VytaJson.decodeFromString(
                            Nutrients.serializer(),
                            it,
                        )
                    },
                status = row.status,
                createdAt = row.created_at,
                updatedAt = row.updated_at,
                deletedAt = row.deleted_at,
            )
        return VytaJson.encodeToJsonElement(DiaryEntryPayload.serializer(), payload).jsonObject
    }

    fun pendingOpIds(): List<String> = env.outbox().map { it.op_id }
}

class TwoDeviceConvergenceTest {
    private val base = 1_800_000_000_000L

    private suspend fun twoSyncedDevices(server: SyncApi): Triple<Device, Device, DiaryEntry> {
        val a = Device(server).also { it.signIn() }
        val b = Device(server).also { it.signIn() }
        a.setTime(base)
        val entry = a.createEntry(100.0)
        a.sync()
        b.sync()
        assertEquals(100.0, b.grams(entry.id))
        return Triple(a, b, entry)
    }

    /** Runs the same concurrent edit with both push orders and returns the final server rows of each run. */
    private suspend fun editBothWays(
        aTime: Long,
        bTime: Long,
        edit: suspend (Device, Device, DiaryEntry) -> Unit,
        check: suspend (FakeSyncServer, Device, Device, DiaryEntry) -> Unit,
    ): List<JsonObject> =
        listOf(true, false).map { aFirst ->
            val server = FakeSyncServer()
            val (a, b, entry) = twoSyncedDevices(server)
            a.setTime(aTime)
            b.setTime(bTime)
            edit(a, b, entry)
            if (aFirst) {
                a.sync()
                b.sync()
                a.sync()
            } else {
                b.sync()
                a.sync()
                b.sync()
            }
            check(server, a, b, entry)
            // Convergence means identical rows, not just identical visible values.
            val serverRow = server.row("diary_entry", entry.id)
            assertEquals(serverRow, a.wireRow(entry.id))
            assertEquals(serverRow, b.wireRow(entry.id))
            // Ids differ between the two runs; the contested row is compared by its content.
            val row =
                server
                    .snapshot()
                    .filterKeys { it.startsWith("diary_entry") }
                    .values
                    .single()
            JsonObject(row - "id" - "food_id" - "unit_id" - "recipe_id" - "created_at")
        }

    @Test
    fun theNewerEditWinsOnBothDevicesWhateverTheSyncOrder() =
        runTest {
            val snapshots =
                editBothWays(
                    aTime = base + 10_000,
                    bTime = base + 20_000,
                    edit = { a, b, entry ->
                        a.editGrams(entry.id, 200.0)
                        b.editGrams(entry.id, 300.0)
                    },
                    check = { server, a, b, entry ->
                        assertEquals(300.0, a.grams(entry.id))
                        assertEquals(300.0, b.grams(entry.id))
                        assertEquals(0, a.env.outbox().size + b.env.outbox().size)
                        assertNotNull(server.row("diary_entry", entry.id))
                    },
                )
            assertEquals(snapshots[0], snapshots[1])
        }

    @Test
    fun equalTimestampsAreBrokenByTheHigherOpId() =
        runTest {
            var expected: Double? = null
            editBothWays(
                aTime = base + 10_000,
                bTime = base + 10_000,
                edit = { a, b, entry ->
                    a.editGrams(entry.id, 200.0)
                    b.editGrams(entry.id, 300.0)
                    expected = if (a.pendingOpIds().single() > b.pendingOpIds().single()) 200.0 else 300.0
                },
                check = { _, a, b, entry ->
                    assertEquals(expected, a.grams(entry.id))
                    assertEquals(expected, b.grams(entry.id))
                },
            )
        }

    @Test
    fun deleteWinsEvenAgainstANewerEdit() =
        runTest {
            val snapshots =
                editBothWays(
                    aTime = base + 10_000,
                    bTime = base + 20_000,
                    edit = { a, b, entry ->
                        a.env.diary.delete(entry.id)
                        b.editGrams(entry.id, 300.0)
                    },
                    check = { _, a, b, entry ->
                        assertNull(a.grams(entry.id))
                        assertNull(b.grams(entry.id))
                        assertEquals(0, a.env.outbox().size + b.env.outbox().size)
                    },
                )
            // Timestamps and kept content of the tombstone depend on arrival order; both runs end as deletes.
            assertTrue(snapshots.all { it.containsKey("deleted_at") && it["deleted_at"] == it["updated_at"] })
        }

    @Test
    fun aFavoriteCanBeRemovedAndAddedAgainAcrossDevices() =
        runTest {
            val server = FakeSyncServer()
            val a = Device(server).also { it.signIn() }
            val b = Device(server).also { it.signIn() }
            a.setTime(base)
            val foodId = a.createEntry(100.0).foodId ?: error("food id")
            a.env.foods.toggleFavorite(foodId)
            a.sync()
            b.sync()
            assertEquals(
                setOf(foodId),
                b.env.foods
                    .observeFavoriteIds()
                    .first(),
            )

            b.setTime(base + 10_000)
            b.env.foods.toggleFavorite(foodId)
            b.sync()
            a.sync()
            assertEquals(
                emptySet(),
                a.env.foods
                    .observeFavoriteIds()
                    .first(),
            )

            a.setTime(base + 20_000)
            a.env.foods.toggleFavorite(foodId)
            a.sync()
            b.sync()
            assertEquals(
                setOf(foodId),
                b.env.foods
                    .observeFavoriteIds()
                    .first(),
            )
        }

    @Test
    fun aLostPushResponseIsReplayedWithoutDuplicatesAndANewDevicePagesThroughHistory() =
        runTest {
            val server = FakeSyncServer()
            val a = Device(server).also { it.signIn() }
            a.setTime(base)
            repeat(7) { a.env.diary.addWater(DAY, 100 + it) }

            server.loseResponses = 1
            assertEquals(SyncOutcome.Failed(SyncError.Network), a.sync())
            assertEquals(7, a.env.outbox().size)
            assertTrue(a.sync() is SyncOutcome.Success)
            assertEquals(0, a.env.outbox().size)
            assertEquals(7, server.snapshot().keys.count { it.startsWith("water_entry") })

            val fresh = Device(server, pullLimit = 3).also { it.signIn() }
            assertEquals(SyncOutcome.Success(0, 0, 7, more = false), fresh.sync())
            assertEquals(
                7,
                fresh.env.diary
                    .observeDay(DAY)
                    .first()
                    .water.size,
            )
        }

    @Test
    fun aStaleAnswerCarriesTheWinnerSoAClockAheadDeviceStillConverges() =
        runTest {
            val server = FakeSyncServer()
            val (a, b, entry) = twoSyncedDevices(server)
            // The server clock is 1 min after base; device B is 4 min ahead (inside the tolerance), device A 1 h.
            server.nowMillis = { base + 60_000 }
            b.setTime(base + 240_000)
            b.editGrams(entry.id, 300.0)
            b.sync()
            a.sync()
            assertEquals(300.0, a.grams(entry.id), "A pulled B's edit and its cursor is now past that row")

            a.setTime(base + 3_600_000)
            a.editGrams(entry.id, 200.0)
            a.sync()

            // A's timestamp was clamped to the server clock, which is older than B's: A lost. Without the
            // winner in the stale answer nothing would ever bring B's row back to A.
            assertEquals(300.0, a.grams(entry.id))
            assertEquals(server.row("diary_entry", entry.id), a.wireRow(entry.id))
            b.sync()
            assertEquals(server.row("diary_entry", entry.id), b.wireRow(entry.id))
            assertEquals(0, a.env.outbox().size)
        }
}
